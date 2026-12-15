package io.chronos.api.controller;

import io.chronos.core.model.RetryPolicy;
import io.chronos.core.model.WorkflowDefinition;
import io.chronos.core.model.WorkflowNode;
import io.chronos.store.exception.DuplicateDefinitionException;
import io.chronos.store.model.ClaimedTask;
import io.chronos.store.model.StoredDefinition;
import io.chronos.store.repository.WorkflowDefinitionRepository;
import io.chronos.store.service.TaskExecutionService;
import io.chronos.store.service.WorkflowDefinitionService;
import jakarta.annotation.PreDestroy;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Local-only demo & Chaos Lab controller for driving the signature order workflow in the UI.
 */
@RestController
@RequestMapping("/api/v1/demo")
@ConditionalOnProperty(name = "chronos.chaos.enabled", havingValue = "true", matchIfMissing = true)
public class LocalDemoController {

    private static final List<String> DEMO_TYPES = List.of(
            "inventory.reserve", "inventory.release",
            "payment.charge", "payment.refund",
            "shipping.create", "email.send"
    );

    private final WorkflowDefinitionService defService;
    private final WorkflowDefinitionRepository defRepo;
    private final TaskExecutionService taskService;
    private final NamedParameterJdbcTemplate jdbc;

    private final AtomicBoolean workerRunning = new AtomicBoolean(false);
    private final AtomicBoolean crashOnNextPayment = new AtomicBoolean(false);
    private ScheduledExecutorService demoPool;

    public LocalDemoController(
            WorkflowDefinitionService defService,
            WorkflowDefinitionRepository defRepo,
            TaskExecutionService taskService,
            NamedParameterJdbcTemplate jdbc
    ) {
        this.defService = defService;
        this.defRepo = defRepo;
        this.taskService = taskService;
        this.jdbc = jdbc;
    }

    @PostMapping("/seed-order")
    public StoredDefinition seedOrder() {
        UUID tenantId = WorkflowDefinitionController.DEFAULT_TENANT_ID;
        var existing = defRepo.findByNameAndVersion(tenantId, "order", 1);
        if (existing.isPresent()) {
            return existing.get();
        }
        WorkflowDefinition order = new WorkflowDefinition("order", 1, List.of(
                new WorkflowNode("reserve", "inventory.reserve", List.of(), "inventory.release", null, null, 30, 0, null, Map.of()),
                new WorkflowNode("charge", "payment.charge", List.of("reserve"), "payment.refund", null, null, 30, 0, null, Map.of()),
                new WorkflowNode("approval", "signal.wait", List.of("charge"), null, "approve", null, null, 0, null, Map.of()),
                new WorkflowNode("ship", "shipping.create", List.of("approval"), null, null, null, 30, 0, new RetryPolicy(1, 500, 1000, 0.0), Map.of()),
                new WorkflowNode("notify", "email.send", List.of("ship"), null, null, null, 30, 0, null, Map.of())
        ));
        try {
            return defService.register(tenantId, order);
        } catch (DuplicateDefinitionException e) {
            return defRepo.findByNameAndVersion(tenantId, "order", 1).orElseThrow();
        }
    }

    @GetMapping("/worker/status")
    public Map<String, Object> workerStatus() {
        return Map.of(
                "running", workerRunning.get(),
                "crashOnNextPayment", crashOnNextPayment.get()
        );
    }

    @PostMapping("/worker/start")
    public Map<String, Object> startDemoWorker() {
        if (workerRunning.compareAndSet(false, true)) {
            demoPool = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "chronos-local-demo-worker");
                t.setDaemon(true);
                return t;
            });
            demoPool.scheduleWithFixedDelay(this::pollOnce, 100, 300, TimeUnit.MILLISECONDS);
        }
        return workerStatus();
    }

    @PostMapping("/worker/crash-next-payment")
    public Map<String, Object> armCrashOnNextPayment() {
        crashOnNextPayment.set(true);
        return workerStatus();
    }

    @PostMapping("/worker/stop")
    public Map<String, Object> stopDemoWorker() {
        workerRunning.set(false);
        if (demoPool != null) {
            demoPool.shutdownNow();
        }
        return workerStatus();
    }

    private void pollOnce() {
        if (!workerRunning.get()) {
            return;
        }
        try {
            taskService.sweepExpiredLeasesAndRetries();
            List<ClaimedTask> tasks = taskService.claimTasks("local-demo-worker", DEMO_TYPES, 2);
            for (ClaimedTask t : tasks) {
                jdbc.update("""
                        INSERT INTO demo_effect (effect_key, request_hash, response_json)
                        VALUES (:k, 'demo', '{"applied":true}'::jsonb)
                        ON CONFLICT (effect_key) DO NOTHING
                        """, new MapSqlParameterSource("k", t.effectKey()));

                if ("payment.charge".equals(t.nodeType()) && crashOnNextPayment.compareAndSet(true, false)) {
                    // Simulate crash after provider commit but before ack
                    stopDemoWorker();
                    return;
                }
                if ("shipping.create".equals(t.nodeType()) && Boolean.TRUE.equals(t.input().get("failShipping"))) {
                    taskService.failTask(t.stepId(), t.fence(), "SHIPPING_FAILED", false);
                    continue;
                }
                taskService.completeTask(t.stepId(), t.fence(), Map.of(
                        "effectKey", t.effectKey(),
                        "nodeType", t.nodeType(),
                        "status", "OK"
                ));
            }
        } catch (Exception ignored) {
        }
    }

    @PreDestroy
    public void cleanup() {
        stopDemoWorker();
    }
}
