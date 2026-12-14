package io.chronos.store.service;

import io.chronos.core.event.WorkflowEvent;
import io.chronos.core.event.WorkflowEventType;
import io.chronos.core.model.RunStatus;
import io.chronos.core.model.StepStatus;
import io.chronos.core.model.WorkflowNode;
import io.chronos.store.exception.ConflictingStateException;
import io.chronos.store.exception.ResourceNotFoundException;
import io.chronos.store.model.StoredStep;
import io.chronos.store.repository.JsonSupport;
import io.chronos.store.repository.StepRunRepository;
import io.chronos.store.repository.WorkflowEventRepository;
import io.chronos.store.repository.WorkflowRunRepository;
import io.chronos.store.service.TaskExecutionService.OutcomeSeq;
import io.chronos.store.service.TaskExecutionService.RunHeader;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class SagaAndSignalService {

    private final NamedParameterJdbcTemplate jdbc;
    private final WorkflowRunRepository runRepo;
    private final StepRunRepository stepRepo;
    private final WorkflowEventRepository eventRepo;
    private final TaskExecutionService taskService;
    private final JsonSupport json;
    private final Clock clock;

    public SagaAndSignalService(
            NamedParameterJdbcTemplate jdbc,
            WorkflowRunRepository runRepo,
            StepRunRepository stepRepo,
            WorkflowEventRepository eventRepo,
            TaskExecutionService taskService,
            JsonSupport json,
            Clock clock
    ) {
        this.jdbc = jdbc;
        this.runRepo = runRepo;
        this.stepRepo = stepRepo;
        this.eventRepo = eventRepo;
        this.taskService = taskService;
        this.json = json;
        this.clock = clock;
    }

    @Transactional
    public void sendSignal(UUID tenantId, UUID runId, String signalName, String dedupeKey, Map<String, Object> payload) {
        runRepo.findById(tenantId, runId)
                .orElseThrow(() -> new ResourceNotFoundException("Workflow run not found: " + runId));

        Instant now = clock.instant();
        OffsetDateTime utcNow = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
        RunHeader run = taskService.lockRun(runId);

        if (run.status().isTerminal()) {
            throw new ConflictingStateException("Cannot signal terminal run: " + runId);
        }

        Map<String, Object> safePayload = payload == null ? Map.of() : payload;
        String effectiveDedupe = (dedupeKey != null && !dedupeKey.isBlank())
                ? dedupeKey
                : signalName + ":" + UUID.randomUUID();

        int inserted = jdbc.update("""
                INSERT INTO signal (id, run_id, signal_name, dedupe_key, payload_json, received_at)
                VALUES (:id, :runId, :signalName, :dedupeKey, CAST(:payload AS jsonb), :now)
                ON CONFLICT (run_id, dedupe_key) DO NOTHING
                """, new MapSqlParameterSource()
                .addValue("id", UUID.randomUUID())
                .addValue("runId", runId)
                .addValue("signalName", signalName)
                .addValue("dedupeKey", effectiveDedupe)
                .addValue("payload", json.toJson(safePayload))
                .addValue("now", utcNow));

        if (inserted == 0) {
            return; // Duplicate dedupeKey: idempotent no-op
        }

        if (run.status() != RunStatus.RUNNING) {
            return;
        }

        List<StoredStep> steps = stepRepo.findByRunId(runId);
        Map<String, WorkflowNode> nodeMap = run.definition().nodeMap();
        long seq = run.nextEventSeq();
        List<WorkflowEvent> events = new ArrayList<>();
        boolean matched = false;

        for (StoredStep s : steps) {
            if (s.status() == StepStatus.WAITING_SIGNAL) {
                WorkflowNode node = nodeMap.get(s.nodeId());
                if (node != null && signalName.equals(node.signal())) {
                    jdbc.update("""
                            UPDATE step_run
                            SET status = 'SUCCEEDED', result_json = CAST(:res AS jsonb)
                            WHERE id = :id
                            """, new MapSqlParameterSource()
                            .addValue("res", json.toJson(safePayload))
                            .addValue("id", s.id()));
                    events.add(new WorkflowEvent(runId, seq++, WorkflowEventType.SIGNAL_RECEIVED, now, s.nodeId(),
                            Map.of("signalName", signalName, "result", safePayload)));
                    matched = true;
                }
            }
        }

        if (matched) {
            OutcomeSeq outcome = taskService.unlockDownstreamAndMaybeComplete(run, seq, now, utcNow, events);
            eventRepo.appendAll(events);
            taskService.updateRunSeq(runId, outcome.nextSeq(), outcome.nextStatus(), utcNow);
        }
    }

    @Transactional
    public RunStatus cancelRun(UUID tenantId, UUID runId) {
        runRepo.findById(tenantId, runId)
                .orElseThrow(() -> new ResourceNotFoundException("Workflow run not found: " + runId));

        Instant now = clock.instant();
        OffsetDateTime utcNow = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
        RunHeader run = taskService.lockRun(runId);

        if (run.status().isTerminal()) {
            throw new ConflictingStateException("Cannot cancel terminal run: " + runId);
        }
        if (run.status() == RunStatus.CANCEL_REQUESTED || run.status() == RunStatus.COMPENSATING) {
            return run.status();
        }

        long seq = run.nextEventSeq();
        List<WorkflowEvent> events = new ArrayList<>();
        events.add(new WorkflowEvent(runId, seq++, WorkflowEventType.CANCEL_REQUESTED, now, null, Map.of()));
        RunHeader cancellingRun = new RunHeader(runId, RunStatus.CANCEL_REQUESTED, seq, run.inputJson(), run.definition());

        OutcomeSeq outcome = taskService.reconcileInFlight(cancellingRun, seq, now, utcNow, events);
        eventRepo.appendAll(events);
        taskService.updateRunSeq(runId, outcome.nextSeq(), outcome.nextStatus(), utcNow);
        return outcome.nextStatus();
    }

    @Transactional
    public void retryFailedCompensation(UUID tenantId, UUID runId, String nodeId) {
        runRepo.findById(tenantId, runId)
                .orElseThrow(() -> new ResourceNotFoundException("Workflow run not found: " + runId));

        Instant now = clock.instant();
        OffsetDateTime utcNow = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
        RunHeader run = taskService.lockRun(runId);

        if (run.status() != RunStatus.COMPENSATION_FAILED) {
            throw new ConflictingStateException("Manual compensation retry only allowed in COMPENSATION_FAILED state");
        }

        StoredStep step = stepRepo.findByRunId(runId).stream()
                .filter(s -> s.nodeId().equals(nodeId))
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Step not found: " + nodeId));

        if (step.status() != StepStatus.COMPENSATION_FAILED) {
            throw new ConflictingStateException("Step is not in COMPENSATION_FAILED state: " + nodeId);
        }

        jdbc.update("""
                UPDATE step_run
                SET status = 'COMPENSATING',
                    max_attempts = GREATEST(max_attempts, attempt + 1),
                    available_at = :now,
                    lease_owner = NULL,
                    lease_until = NULL,
                    error_code = NULL
                WHERE id = :id
                """, new MapSqlParameterSource("now", utcNow).addValue("id", step.id()));

        long seq = run.nextEventSeq();
        eventRepo.appendAll(List.of(
                new WorkflowEvent(runId, seq++, WorkflowEventType.COMPENSATION_STARTED, now, null, Map.of("manualRetry", nodeId)),
                new WorkflowEvent(runId, seq++, WorkflowEventType.STEP_COMPENSATING, now, nodeId, Map.of("manualRetry", true))
        ));
        taskService.updateRunSeq(runId, seq, RunStatus.COMPENSATING, utcNow);
    }
}
