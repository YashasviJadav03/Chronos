package io.chronos.store;

import io.chronos.core.event.WorkflowEvent;
import io.chronos.core.event.WorkflowEventType;
import io.chronos.core.model.RunStatus;
import io.chronos.core.model.WorkflowDefinition;
import io.chronos.core.model.WorkflowNode;
import io.chronos.store.exception.IdempotencyConflictException;
import io.chronos.store.model.RunPage;
import io.chronos.store.model.StoredRun;
import io.chronos.store.repository.WorkflowEventRepository;
import io.chronos.store.repository.WorkflowRunRepository;
import io.chronos.store.service.WorkflowDefinitionService;
import io.chronos.store.service.WorkflowRunService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Testcontainers
@SpringBootTest(classes = StoreTestApplication.class)
class DurableStoreIT {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16.6-alpine")
            .withDatabaseName("chronos")
            .withUsername("chronos")
            .withPassword("chronos_test");

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired
    WorkflowDefinitionService definitionService;

    @Autowired
    WorkflowRunService runService;

    @Autowired
    WorkflowRunRepository runRepo;

    @Autowired
    WorkflowEventRepository eventRepo;

    @Autowired
    TransactionTemplate txTemplate;

    @Autowired
    JdbcTemplate jdbc;

    private WorkflowDefinition sampleOrderDef(String name) {
        return new WorkflowDefinition(name, 1, List.of(
                new WorkflowNode("reserve", "inventory.reserve", List.of(), "inventory.release", null, null, 30, 0, null, Map.of()),
                new WorkflowNode("charge", "payment.charge", List.of("reserve"), "payment.refund", null, null, 30, 0, null, Map.of())
        ));
    }

    @Test
    void fiftySimultaneousIdenticalStartsYieldOneRun() throws Exception {
        UUID tenantId = UUID.randomUUID();
        definitionService.register(tenantId, sampleOrderDef("order-concurrent"));

        int threads = 50;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);

        List<Callable<UUID>> tasks = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            tasks.add(() -> {
                ready.countDown();
                start.await();
                StoredRun run = runService.startRun(
                        tenantId, "order-concurrent", 1, "idem-50", Map.of("orderId", "ord-123", "amount", 42));
                return run.id();
            });
        }

        List<Future<UUID>> futures = new ArrayList<>();
        for (Callable<UUID> task : tasks) {
            futures.add(pool.submit(task));
        }
        ready.await();
        start.countDown();

        Set<UUID> returnedIds = new HashSet<>();
        for (Future<UUID> f : futures) {
            returnedIds.add(f.get());
        }
        pool.shutdown();

        assertEquals(1, returnedIds.size());
        UUID runId = returnedIds.iterator().next();

        Integer runCount = jdbc.queryForObject(
                "SELECT count(*) FROM workflow_run WHERE tenant_id = ? AND start_key = ?",
                Integer.class, tenantId, "idem-50");
        assertEquals(1, runCount);

        List<WorkflowEvent> events = runService.getEvents(tenantId, runId, 0);
        assertEquals(3, events.size()); // RUN_CREATED, RUN_STARTED, STEP_READY(reserve)
        assertEquals(1L, events.get(0).seq());
        assertEquals(2L, events.get(1).seq());
        assertEquals(3L, events.get(2).seq());
    }

    @Test
    void conflictingPayloadWithSameKeyThrowsIdempotencyConflict() {
        UUID tenantId = UUID.randomUUID();
        definitionService.register(tenantId, sampleOrderDef("order-conflict"));

        runService.startRun(tenantId, "order-conflict", 1, "idem-conflict", Map.of("amount", 100));

        assertThrows(IdempotencyConflictException.class, () ->
                runService.startRun(tenantId, "order-conflict", 1, "idem-conflict", Map.of("amount", 999)));
    }

    @Test
    void failedTransactionLeavesNeitherOrphanEventNorState() {
        UUID tenantId = UUID.randomUUID();
        var def = definitionService.register(tenantId, sampleOrderDef("order-rollback"));
        UUID orphanRunId = UUID.randomUUID();

        assertThrows(RuntimeException.class, () -> txTemplate.executeWithoutResult(status -> {
            runRepo.insertIfAbsent(
                    orphanRunId, tenantId, def.id(), RunStatus.RUNNING,
                    "idem-rollback", "hash-1", Map.of("k", "v"), 2L, Instant.now());
            eventRepo.appendAll(List.of(
                    new WorkflowEvent(orphanRunId, 1L, WorkflowEventType.RUN_CREATED, Instant.now(), null, Map.of())
            ));
            throw new RuntimeException("Simulated crash after event insert");
        }));

        Integer runCount = jdbc.queryForObject("SELECT count(*) FROM workflow_run WHERE id = ?", Integer.class, orphanRunId);
        Integer eventCount = jdbc.queryForObject("SELECT count(*) FROM workflow_event WHERE run_id = ?", Integer.class, orphanRunId);
        assertEquals(0, runCount);
        assertEquals(0, eventCount);
    }

    @Test
    void cursorPaginationReturnsAllRunsWithoutDuplicates() {
        UUID tenantId = UUID.randomUUID();
        definitionService.register(tenantId, sampleOrderDef("order-page"));

        for (int i = 0; i < 5; i++) {
            runService.startRun(tenantId, "order-page", 1, "page-key-" + i, Map.of("idx", i));
        }

        RunPage page1 = runService.listRuns(tenantId, RunStatus.RUNNING, null, 3);
        assertEquals(3, page1.items().size());
        assertNotNull(page1.nextCursor());

        RunPage page2 = runService.listRuns(tenantId, RunStatus.RUNNING, page1.nextCursor(), 3);
        assertEquals(2, page2.items().size());
        assertTrue(page2.nextCursor() == null);

        Set<UUID> allIds = new HashSet<>();
        page1.items().forEach(r -> allIds.add(r.id()));
        page2.items().forEach(r -> allIds.add(r.id()));
        assertEquals(5, allIds.size());
    }
}
