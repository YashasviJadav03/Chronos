package io.chronos.api;

import io.chronos.api.controller.WorkflowRunController.InterveneRequest;
import io.chronos.api.controller.WorkflowRunController.SignalRequest;
import io.chronos.api.controller.WorkflowRunController.StartRunRequest;
import io.chronos.api.controller.WorkflowRunController.StartRunResponse;
import io.chronos.core.event.RunProjection;
import io.chronos.core.event.RunReducer;
import io.chronos.core.event.WorkflowEvent;
import io.chronos.core.model.RetryPolicy;
import io.chronos.core.model.RunStatus;
import io.chronos.core.model.StepStatus;
import io.chronos.core.model.WorkflowDefinition;
import io.chronos.core.model.WorkflowNode;
import io.chronos.store.model.RunDetail;
import io.chronos.store.repository.WorkflowEventRepository;
import io.chronos.store.service.TaskExecutionService;
import io.chronos.worker.ActivityFailureException;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

@Testcontainers
@SpringBootTest(
        classes = ChronosApiApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
class SagaSignalsTimersIT {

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
    WorkflowEventRepository eventRepo;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void shippingFailureCompensatesRefundAndInventoryReleaseOnceInReverseOrder() throws Exception {
        WorkflowDefinition order = new WorkflowDefinition("order-saga", 1, List.of(
                new WorkflowNode("reserve", "inventory.reserve", List.of(), "inventory.release", null, null, 30, 0, null, Map.of()),
                new WorkflowNode("charge", "payment.charge", List.of("reserve"), "payment.refund", null, null, 30, 0, null, Map.of()),
                new WorkflowNode("approval", "signal.wait", List.of("charge"), null, "approve", null, null, 0, null, Map.of()),
                new WorkflowNode("ship", "shipping.create", List.of("approval"), null, null, null, 30, 0, new RetryPolicy(1, 100, 100, 0.0), Map.of()),
                new WorkflowNode("notify", "email.send", List.of("ship"), null, null, null, 30, 0, null, Map.of())
        ));
        assertEquals(HttpStatus.CREATED, rest.postForEntity("/api/v1/definitions", order, Map.class).getStatusCode());

        HttpHeaders headers = new HttpHeaders();
        headers.set("Idempotency-Key", "saga-order-1");
        UUID runId = rest.postForEntity("/api/v1/runs",
                new HttpEntity<>(new StartRunRequest("order-saga", 1, Map.of("orderId", "ord-saga")), headers),
                StartRunResponse.class).getBody().runId();

        List<String> compOrder = Collections.synchronizedList(new ArrayList<>());
        java.util.function.Function<String, Map<String, Object>> applyEffect = key -> {
            jdbc.update("""
                    INSERT INTO demo_effect (effect_key, request_hash, response_json)
                    VALUES (?, 'h', '{"ok":true}'::jsonb)
                    ON CONFLICT (effect_key) DO NOTHING
                    """, key);
            return Map.of("effectKey", key);
        };

        ChronosWorker worker = new ChronosWorker("saga-worker", new ChronosWorkerClient("http://localhost:" + port), 2, 100, 5_000)
                .register("inventory.reserve", ctx -> applyEffect.apply(ctx.effectKey()))
                .register("payment.charge", ctx -> applyEffect.apply(ctx.effectKey()))
                .register("shipping.create", ctx -> {
                    throw new ActivityFailureException("CARRIER_DOWN", false, "Shipping failed");
                })
                .register("payment.refund", ctx -> {
                    compOrder.add("payment.refund");
                    return applyEffect.apply(ctx.effectKey());
                })
                .register("inventory.release", ctx -> {
                    compOrder.add("inventory.release");
                    return applyEffect.apply(ctx.effectKey());
                });
        worker.start();

        // Wait until approval reaches WAITING_SIGNAL
        awaitStepStatus(runId, "approval", StepStatus.WAITING_SIGNAL);

        // Send duplicate signal -> idempotent
        SignalRequest sig = new SignalRequest("approve", "dedupe-approve-1", Map.of("approvedBy", "ops"));
        assertEquals(HttpStatus.ACCEPTED, rest.postForEntity("/api/v1/runs/" + runId + "/signals", sig, Void.class).getStatusCode());
        assertEquals(HttpStatus.ACCEPTED, rest.postForEntity("/api/v1/runs/" + runId + "/signals", sig, Void.class).getStatusCode());

        // Wait for run to reach COMPENSATED
        RunDetail detail = awaitRunStatus(runId, RunStatus.COMPENSATED);
        worker.shutdown(3_000);

        assertEquals(RunStatus.COMPENSATED, detail.run().status());
        assertEquals(List.of("payment.refund", "inventory.release"), compOrder);

        Integer refundCount = jdbc.queryForObject(
                "SELECT count(*) FROM demo_effect WHERE effect_key = ?",
                Integer.class, runId + ":charge:compensate");
        Integer releaseCount = jdbc.queryForObject(
                "SELECT count(*) FROM demo_effect WHERE effect_key = ?",
                Integer.class, runId + ":reserve:compensate");
        assertEquals(1, refundCount);
        assertEquals(1, releaseCount);

        // Rebuild run projection from persisted event log and compare to DB snapshot
        List<WorkflowEvent> persistedEvents = eventRepo.findByRunIdAfterSeq(runId, 0);
        RunProjection replayed = RunReducer.reduce(
                RunProjection.empty(runId, List.of("reserve", "charge", "approval", "ship", "notify"), detail.run().createdAt()),
                persistedEvents);
        assertEquals(detail.run().status(), replayed.status());
        detail.steps().forEach(s -> assertEquals(s.status(), replayed.steps().get(s.nodeId()).status()));
    }

    @Test
    void failedRefundIsVisibleAsCompensationFailedAndRecoversViaManualIntervention() throws Exception {
        WorkflowDefinition order = new WorkflowDefinition("order-comp-fail", 1, List.of(
                new WorkflowNode("reserve", "inventory.reserve", List.of(), "inventory.release", null, null, 30, 0, null, Map.of()),
                new WorkflowNode("charge", "payment.charge", List.of("reserve"), "payment.refund", null, null, 30, 0, new RetryPolicy(1, 100, 100, 0.0), Map.of()),
                new WorkflowNode("ship", "shipping.create", List.of("charge"), null, null, null, 30, 0, new RetryPolicy(1, 100, 100, 0.0), Map.of())
        ));
        rest.postForEntity("/api/v1/definitions", order, Map.class);

        HttpHeaders headers = new HttpHeaders();
        headers.set("Idempotency-Key", "saga-fail-1");
        UUID runId = rest.postForEntity("/api/v1/runs",
                new HttpEntity<>(new StartRunRequest("order-comp-fail", 1, Map.of()), headers),
                StartRunResponse.class).getBody().runId();

        AtomicBoolean failRefund = new AtomicBoolean(true);
        ChronosWorker worker = new ChronosWorker("comp-fail-worker", new ChronosWorkerClient("http://localhost:" + port), 2, 100, 5_000)
                .register("inventory.reserve", ctx -> Map.of("ok", true))
                .register("payment.charge", ctx -> Map.of("ok", true))
                .register("shipping.create", ctx -> {
                    throw new ActivityFailureException("SHIP_ERR", false, "Permanent ship error");
                })
                .register("payment.refund", ctx -> {
                    if (failRefund.get()) {
                        throw new ActivityFailureException("REFUND_GATEWAY_DOWN", false, "Refund rejected");
                    }
                    return Map.of("refunded", true);
                })
                .register("inventory.release", ctx -> Map.of("released", true));
        worker.start();

        RunDetail failedComp = awaitRunStatus(runId, RunStatus.COMPENSATION_FAILED);
        assertEquals(RunStatus.COMPENSATION_FAILED, failedComp.run().status());
        StepStatus chargeStatus = failedComp.steps().stream()
                .filter(s -> s.nodeId().equals("charge")).findFirst().orElseThrow().status();
        assertEquals(StepStatus.COMPENSATION_FAILED, chargeStatus);

        // Fix refund gateway and trigger manual intervention
        failRefund.set(false);
        assertEquals(HttpStatus.ACCEPTED,
                rest.postForEntity("/api/v1/runs/" + runId + "/intervene", new InterveneRequest("charge"), Void.class).getStatusCode());

        RunDetail recovered = awaitRunStatus(runId, RunStatus.COMPENSATED);
        worker.shutdown(3_000);
        assertEquals(RunStatus.COMPENSATED, recovered.run().status());
    }

    @Test
    void signalBeforeWaitAndPersistedTimerAndCancelWork() throws Exception {
        WorkflowDefinition sigTimerDef = new WorkflowDefinition("signal-timer-cancel", 1, List.of(
                new WorkflowNode("step1", "inventory.reserve", List.of(), "inventory.release", null, null, 30, 0, null, Map.of()),
                new WorkflowNode("waitSig", "signal.wait", List.of("step1"), null, "go", null, null, 0, null, Map.of()),
                new WorkflowNode("waitTimer", "timer.wait", List.of("waitSig"), null, null, 1, null, 0, null, Map.of()),
                new WorkflowNode("step2", "email.send", List.of("waitTimer"), null, null, null, 30, 0, null, Map.of())
        ));
        rest.postForEntity("/api/v1/definitions", sigTimerDef, Map.class);

        HttpHeaders headers = new HttpHeaders();
        headers.set("Idempotency-Key", "sig-before-wait-1");
        UUID runId = rest.postForEntity("/api/v1/runs",
                new HttpEntity<>(new StartRunRequest("signal-timer-cancel", 1, Map.of()), headers),
                StartRunResponse.class).getBody().runId();

        // Send signal BEFORE step1 has even been claimed (waitSig is still BLOCKED)
        assertEquals(HttpStatus.ACCEPTED,
                rest.postForEntity("/api/v1/runs/" + runId + "/signals",
                        new SignalRequest("go", "early-sig-1", Map.of("early", true)), Void.class).getStatusCode());

        ChronosWorker worker = new ChronosWorker("sig-timer-worker", new ChronosWorkerClient("http://localhost:" + port), 2, 100, 5_000)
                .register("inventory.reserve", ctx -> Map.of("ok", true))
                .register("email.send", ctx -> Map.of("sent", true));
        worker.start();

        // Wait for timer to be created, sleep 1.2s, and sweep timer
        awaitStepStatus(runId, "waitTimer", StepStatus.WAITING_TIMER);
        Thread.sleep(1_200);
        taskService.sweepExpiredLeasesAndRetries();

        RunDetail done = awaitRunStatus(runId, RunStatus.SUCCEEDED);
        worker.shutdown(3_000);
        assertEquals(RunStatus.SUCCEEDED, done.run().status());

        // Cooperative cancel on a run with no compensable completed steps -> CANCELLED
        HttpHeaders cancelHeaders = new HttpHeaders();
        cancelHeaders.set("Idempotency-Key", "cancel-key-1");
        UUID cancelRunId = rest.postForEntity("/api/v1/runs",
                new HttpEntity<>(new StartRunRequest("signal-timer-cancel", 1, Map.of()), cancelHeaders),
                StartRunResponse.class).getBody().runId();
        var cancelRes = rest.postForEntity("/api/v1/runs/" + cancelRunId + "/cancel", null, Map.class);
        assertEquals(HttpStatus.ACCEPTED, cancelRes.getStatusCode());
        assertEquals("CANCELLED", cancelRes.getBody().get("status"));
    }

    private void awaitStepStatus(UUID runId, String nodeId, StepStatus expected) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 15_000;
        while (System.currentTimeMillis() < deadline) {
            RunDetail detail = rest.getForEntity("/api/v1/runs/" + runId, RunDetail.class).getBody();
            if (detail != null && detail.steps().stream().anyMatch(s -> s.nodeId().equals(nodeId) && s.status() == expected)) {
                return;
            }
            Thread.sleep(150);
        }
        throw new AssertionError("Timed out waiting for step " + nodeId + " to reach " + expected);
    }

    private RunDetail awaitRunStatus(UUID runId, RunStatus expected) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 15_000;
        RunDetail detail = null;
        while (System.currentTimeMillis() < deadline) {
            detail = rest.getForEntity("/api/v1/runs/" + runId, RunDetail.class).getBody();
            if (detail != null && detail.run().status() == expected) {
                return detail;
            }
            Thread.sleep(150);
        }
        assertNotNull(detail);
        throw new AssertionError("Timed out waiting for run " + runId + " to reach " + expected + ", last=" + detail.run().status());
    }
}
