package io.chronos.api;

import io.chronos.api.controller.WorkflowRunController.StartRunRequest;
import io.chronos.api.controller.WorkflowRunController.StartRunResponse;
import io.chronos.core.model.RetryPolicy;
import io.chronos.core.model.RunStatus;
import io.chronos.core.model.StepStatus;
import io.chronos.core.model.WorkflowDefinition;
import io.chronos.core.model.WorkflowNode;
import io.chronos.store.model.RunDetail;
import io.chronos.store.service.TaskExecutionService;
import io.chronos.worker.ChronosWorker;
import io.chronos.worker.ChronosWorkerClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Testcontainers
@SpringBootTest(
        classes = ChronosApiApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"chronos.lease-seconds=2"}
)
class SchedulerAndWorkersIT {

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

    @LocalServerPort
    int port;

    @Autowired
    TestRestTemplate rest;

    @Autowired
    TaskExecutionService taskService;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void twoWorkersExecuteDiamondDagWithCrashRecoveryAndSingleProviderEffectPerKey() throws Exception {
        WorkflowDefinition diamond = new WorkflowDefinition("diamond-order", 1, List.of(
                new WorkflowNode("root", "inventory.reserve", List.of(), "inventory.release", null, null, 30, 0, null, Map.of()),
                new WorkflowNode("left", "payment.charge", List.of("root"), "payment.refund", null, null, 30, 0, new RetryPolicy(3, 100, 1000, 0.0), Map.of()),
                new WorkflowNode("right", "shipping.create", List.of("root"), null, null, null, 30, 0, null, Map.of()),
                new WorkflowNode("join", "email.send", List.of("left", "right"), null, null, null, 30, 0, null, Map.of())
        ));
        assertEquals(HttpStatus.CREATED, rest.postForEntity("/api/v1/definitions", diamond, Map.class).getStatusCode());

        HttpHeaders headers = new HttpHeaders();
        headers.set("Idempotency-Key", "diamond-crash-1");
        ResponseEntity<StartRunResponse> startRes = rest.postForEntity(
                "/api/v1/runs",
                new HttpEntity<>(new StartRunRequest("diamond-order", 1, Map.of("orderId", "ord-77")), headers),
                StartRunResponse.class);
        assertEquals(HttpStatus.ACCEPTED, startRes.getStatusCode());
        UUID runId = startRes.getBody().runId();

        String baseUrl = "http://localhost:" + port;
        CountDownLatch crashSignal = new CountDownLatch(1);
        AtomicBoolean crashedOnce = new AtomicBoolean(false);

        ChronosWorker worker1 = new ChronosWorker("worker-1", new ChronosWorkerClient(baseUrl), 2, 100, 5_000);
        ChronosWorker worker2 = new ChronosWorker("worker-2", new ChronosWorkerClient(baseUrl), 2, 100, 5_000);

        // Idempotent effect recorder against demo_effect table
        java.util.function.Function<String, Map<String, Object>> applyIdempotentEffect = (effectKey) -> {
            jdbc.update("""
                    INSERT INTO demo_effect (effect_key, request_hash, response_json)
                    VALUES (?, 'hash', '{"applied":true}'::jsonb)
                    ON CONFLICT (effect_key) DO NOTHING
                    """, effectKey);
            return Map.of("effectKey", effectKey, "applied", true);
        };

        worker1.register("inventory.reserve", ctx -> applyIdempotentEffect.apply(ctx.effectKey()))
                .register("payment.charge", ctx -> {
                    Map<String, Object> receipt = applyIdempotentEffect.apply(ctx.effectKey());
                    if (crashedOnce.compareAndSet(false, true)) {
                        crashSignal.countDown();
                        // Simulate worker crash AFTER provider commit but BEFORE completion ack
                        Thread.sleep(10_000);
                    }
                    return receipt;
                });

        worker2.register("shipping.create", ctx -> applyIdempotentEffect.apply(ctx.effectKey()))
                .register("payment.charge", ctx -> applyIdempotentEffect.apply(ctx.effectKey()))
                .register("email.send", ctx -> applyIdempotentEffect.apply(ctx.effectKey()));

        worker1.start();

        assertTrue(crashSignal.await(10, TimeUnit.SECONDS), "Worker 1 should claim payment.charge and crash");
        worker1.stopNow();
        worker2.start();

        // Wait for 2s lease expiry, sweep expired leases & retries until run succeeds
        long deadline = System.currentTimeMillis() + 15_000;
        RunDetail detail = null;
        while (System.currentTimeMillis() < deadline) {
            taskService.sweepExpiredLeasesAndRetries();
            detail = rest.getForEntity("/api/v1/runs/" + runId, RunDetail.class).getBody();
            if (detail != null && detail.run().status() == RunStatus.SUCCEEDED) {
                break;
            }
            Thread.sleep(250);
        }

        worker2.shutdown(3_000);

        assertNotNull(detail);
        assertEquals(RunStatus.SUCCEEDED, detail.run().status());
        detail.steps().forEach(s -> assertEquals(StepStatus.SUCCEEDED, s.status()));

        // Verify provider effect count remains exactly 1 per key (4 nodes -> 4 unique effect keys)
        Integer totalEffects = jdbc.queryForObject(
                "SELECT count(*) FROM demo_effect WHERE effect_key LIKE ?",
                Integer.class, runId + ":%");
        assertEquals(4, totalEffects);
    }

    @Test
    void staleFenceRejectedAndRepeatedCompletionIsIdempotent() throws Exception {
        WorkflowDefinition single = new WorkflowDefinition("fence-test", 1, List.of(
                new WorkflowNode("step1", "inventory.reserve", List.of(), null, null, null, 30, 0, new RetryPolicy(3, 100, 1000, 0.0), Map.of())
        ));
        rest.postForEntity("/api/v1/definitions", single, Map.class);

        HttpHeaders headers = new HttpHeaders();
        headers.set("Idempotency-Key", "fence-key-1");
        UUID runId = rest.postForEntity("/api/v1/runs",
                new HttpEntity<>(new StartRunRequest("fence-test", 1, Map.of()), headers),
                StartRunResponse.class).getBody().runId();

        ChronosWorkerClient client = new ChronosWorkerClient("http://localhost:" + port);
        var claim1 = client.claim("w-stale", List.of("inventory.reserve"), 1);
        assertEquals(1, claim1.size());
        UUID stepId = claim1.get(0).stepId();
        long fence1 = claim1.get(0).fence();
        assertEquals(1L, fence1);

        // Wait for 2s lease to expire, sweep -> RETRY_WAIT, then wait 150ms and sweep -> READY
        Thread.sleep(2_200);
        taskService.sweepExpiredLeasesAndRetries();
        Thread.sleep(150);
        taskService.sweepExpiredLeasesAndRetries();

        var claim2 = client.claim("w-fresh", List.of("inventory.reserve"), 1);
        assertEquals(1, claim2.size());
        long fence2 = claim2.get(0).fence();
        assertEquals(2L, fence2);

        // Stale worker heartbeat -> 409 (client returns false)
        assertFalse(client.heartbeat(stepId, fence1));

        // Stale worker completion -> 409
        ResponseEntity<Map> staleComplete = rest.postForEntity(
                "/internal/v1/tasks/" + stepId + "/complete",
                Map.of("fence", fence1, "result", Map.of("ok", true)),
                Map.class);
        assertEquals(HttpStatus.CONFLICT, staleComplete.getStatusCode());

        // Fresh worker completion -> 200, and repeat with same fence + result -> 200
        ResponseEntity<Map> ok1 = rest.postForEntity(
                "/internal/v1/tasks/" + stepId + "/complete",
                Map.of("fence", fence2, "result", Map.of("ok", true)),
                Map.class);
        assertEquals(HttpStatus.OK, ok1.getStatusCode());

        ResponseEntity<Map> okRepeat = rest.postForEntity(
                "/internal/v1/tasks/" + stepId + "/complete",
                Map.of("fence", fence2, "result", Map.of("ok", true)),
                Map.class);
        assertEquals(HttpStatus.OK, okRepeat.getStatusCode());
    }
}
