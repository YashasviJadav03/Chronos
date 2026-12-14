package io.chronos.store.service;

import io.chronos.core.dag.DagValidator;
import io.chronos.core.event.WorkflowEvent;
import io.chronos.core.event.WorkflowEventType;
import io.chronos.core.model.RunStatus;
import io.chronos.core.model.StepStatus;
import io.chronos.core.model.WorkflowNode;
import io.chronos.store.exception.IdempotencyConflictException;
import io.chronos.store.exception.ResourceNotFoundException;
import io.chronos.store.model.RunDetail;
import io.chronos.store.model.RunPage;
import io.chronos.store.model.StoredDefinition;
import io.chronos.store.model.StoredRun;
import io.chronos.store.model.StoredStep;
import io.chronos.store.repository.JsonSupport;
import io.chronos.store.repository.StepRunRepository;
import io.chronos.store.repository.WorkflowDefinitionRepository;
import io.chronos.store.repository.WorkflowEventRepository;
import io.chronos.store.repository.WorkflowRunRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

@Service
public class WorkflowRunService {

    private final WorkflowDefinitionRepository definitionRepo;
    private final WorkflowRunRepository runRepo;
    private final StepRunRepository stepRepo;
    private final WorkflowEventRepository eventRepo;
    private final NamedParameterJdbcTemplate jdbc;
    private final JsonSupport json;
    private final DagValidator dagValidator = new DagValidator();

    public WorkflowRunService(
            WorkflowDefinitionRepository definitionRepo,
            WorkflowRunRepository runRepo,
            StepRunRepository stepRepo,
            WorkflowEventRepository eventRepo,
            NamedParameterJdbcTemplate jdbc,
            JsonSupport json
    ) {
        this.definitionRepo = definitionRepo;
        this.runRepo = runRepo;
        this.stepRepo = stepRepo;
        this.eventRepo = eventRepo;
        this.jdbc = jdbc;
        this.json = json;
    }

    @Transactional
    public StoredRun startRun(
            UUID tenantId,
            String definitionName,
            int definitionVersion,
            String idempotencyKey,
            Map<String, Object> input
    ) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("Idempotency-Key is required");
        }
        Map<String, Object> safeInput = input == null ? Map.of() : input;

        StoredDefinition def = definitionRepo.findByNameAndVersion(tenantId, definitionName, definitionVersion)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Workflow definition not found: " + definitionName + " v" + definitionVersion));

        Map<String, Object> hashBasis = new LinkedHashMap<>();
        hashBasis.put("definitionId", def.id().toString());
        hashBasis.put("input", safeInput);
        String requestHash = json.sha256Canonical(hashBasis);

        UUID runId = UUID.randomUUID();
        Instant now = Instant.now();

        List<String> topoOrder = dagValidator.validateAndSort(def.definition());
        Map<String, Integer> topoIndex = new HashMap<>();
        for (int i = 0; i < topoOrder.size(); i++) {
            topoIndex.put(topoOrder.get(i), i);
        }

        List<StoredStep> steps = new ArrayList<>();
        List<WorkflowEvent> events = new ArrayList<>();
        List<Map<String, Object>> pendingTimers = new ArrayList<>();
        long seq = 1L;
        events.add(new WorkflowEvent(runId, seq++, WorkflowEventType.RUN_CREATED, now, null, Map.of(
                "definitionName", def.name(),
                "definitionVersion", def.version()
        )));
        events.add(new WorkflowEvent(runId, seq++, WorkflowEventType.RUN_STARTED, now, null, Map.of()));

        for (WorkflowNode node : def.definition().nodes()) {
            boolean isRoot = node.dependsOn().isEmpty();
            StepStatus status;
            if (!isRoot) {
                status = StepStatus.BLOCKED;
            } else if (node.isSignalWait()) {
                status = StepStatus.WAITING_SIGNAL;
                events.add(new WorkflowEvent(runId, seq++, WorkflowEventType.STEP_WAITING_SIGNAL, now, node.id(), Map.of()));
            } else if (node.isTimerWait()) {
                status = StepStatus.WAITING_TIMER;
                Instant dueAt = now.plusSeconds(node.timerSeconds() != null ? node.timerSeconds() : 1);
                pendingTimers.add(Map.of("id", UUID.randomUUID(), "nodeId", node.id(), "dueAt", dueAt));
                events.add(new WorkflowEvent(runId, seq++, WorkflowEventType.STEP_WAITING_TIMER, now, node.id(), Map.of("dueAt", dueAt.toString())));
            } else {
                status = StepStatus.READY;
                events.add(new WorkflowEvent(runId, seq++, WorkflowEventType.STEP_READY, now, node.id(), Map.of()));
            }

            String compType = (node.compensate() != null && !node.compensate().isBlank()) ? node.compensate() : null;
            steps.add(new StoredStep(
                    UUID.randomUUID(),
                    runId,
                    node.id(),
                    node.type(),
                    compType,
                    topoIndex.get(node.id()),
                    status,
                    0,
                    node.effectiveRetryPolicy().maxAttempts(),
                    node.priority(),
                    status == StepStatus.READY ? now : null,
                    null,
                    null,
                    0L,
                    null,
                    null,
                    runId + ":" + node.id() + ":forward",
                    compType != null ? runId + ":" + node.id() + ":compensate" : null
            ));
        }

        boolean inserted = runRepo.insertIfAbsent(
                runId, tenantId, def.id(), RunStatus.RUNNING, idempotencyKey, requestHash, safeInput, seq, now);

        if (!inserted) {
            StoredRun existing = runRepo.findByStartKey(tenantId, idempotencyKey)
                    .orElseThrow(() -> new IllegalStateException("Concurrent run disappeared for key: " + idempotencyKey));
            if (!existing.requestHash().equals(requestHash)) {
                throw new IdempotencyConflictException(
                        "Idempotency-Key already used with a different payload: " + idempotencyKey);
            }
            return existing;
        }

        stepRepo.insertAll(steps);
        for (Map<String, Object> t : pendingTimers) {
            jdbc.update("""
                    INSERT INTO timer (id, run_id, node_id, due_at)
                    VALUES (:id, :runId, :nodeId, :dueAt)
                    """, new MapSqlParameterSource()
                    .addValue("id", t.get("id"))
                    .addValue("runId", runId)
                    .addValue("nodeId", t.get("nodeId"))
                    .addValue("dueAt", OffsetDateTime.ofInstant((Instant) t.get("dueAt"), ZoneOffset.UTC)));
        }
        eventRepo.appendAll(events);

        return new StoredRun(
                runId, tenantId, def.id(), RunStatus.RUNNING, idempotencyKey, requestHash,
                safeInput, null, seq, now, now, 0L
        );
    }

    @Transactional(readOnly = true)
    public RunDetail getRun(UUID tenantId, UUID runId) {
        StoredRun run = runRepo.findById(tenantId, runId)
                .orElseThrow(() -> new ResourceNotFoundException("Workflow run not found: " + runId));
        List<StoredStep> steps = stepRepo.findByRunId(runId);
        return new RunDetail(run, steps);
    }

    @Transactional(readOnly = true)
    public RunPage listRuns(UUID tenantId, RunStatus status, String cursor, int limit) {
        return runRepo.listRuns(tenantId, status, cursor, limit);
    }

    @Transactional(readOnly = true)
    public List<WorkflowEvent> getEvents(UUID tenantId, UUID runId, long afterSeq) {
        runRepo.findById(tenantId, runId)
                .orElseThrow(() -> new ResourceNotFoundException("Workflow run not found: " + runId));
        return eventRepo.findByRunIdAfterSeq(runId, afterSeq);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> getAttempts(UUID tenantId, UUID runId) {
        runRepo.findById(tenantId, runId)
                .orElseThrow(() -> new ResourceNotFoundException("Workflow run not found: " + runId));
        return jdbc.query("""
                SELECT ta.id, ta.step_id, sr.node_id, ta.attempt_no, ta.fence, ta.worker_id,
                       ta.started_at, ta.ended_at, ta.outcome, ta.is_compensation,
                       ta.error_json::text AS error_json
                FROM task_attempt ta
                JOIN step_run sr ON sr.id = ta.step_id
                WHERE sr.run_id = :runId
                ORDER BY ta.started_at ASC, ta.attempt_no ASC
                """, new MapSqlParameterSource("runId", runId), (rs, rowNum) -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", rs.getObject("id", UUID.class));
            row.put("stepId", rs.getObject("step_id", UUID.class));
            row.put("nodeId", rs.getString("node_id"));
            row.put("attemptNo", rs.getInt("attempt_no"));
            row.put("fence", rs.getLong("fence"));
            row.put("workerId", rs.getString("worker_id"));
            row.put("startedAt", rs.getObject("started_at", OffsetDateTime.class).toInstant());
            OffsetDateTime ended = rs.getObject("ended_at", OffsetDateTime.class);
            row.put("endedAt", ended == null ? null : ended.toInstant());
            row.put("outcome", rs.getString("outcome"));
            row.put("compensation", rs.getBoolean("is_compensation"));
            String err = rs.getString("error_json");
            row.put("error", err == null ? null : json.toMap(err));
            return row;
        });
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getOverview(UUID tenantId) {
        Map<String, Object> counts = jdbc.queryForMap("""
                SELECT
                    COUNT(*) AS total_runs,
                    COUNT(*) FILTER (WHERE status IN ('PENDING', 'RUNNING', 'COMPENSATING', 'CANCEL_REQUESTED')) AS active_runs,
                    COUNT(*) FILTER (WHERE status = 'SUCCEEDED') AS succeeded_runs,
                    COUNT(*) FILTER (WHERE status IN ('FAILED', 'COMPENSATION_FAILED')) AS failed_runs,
                    COUNT(*) FILTER (WHERE status = 'COMPENSATED') AS compensated_runs,
                    COALESCE(PERCENTILE_CONT(0.95) WITHIN GROUP (
                        ORDER BY EXTRACT(EPOCH FROM (updated_at - created_at)) * 1000
                    ) FILTER (WHERE status IN ('SUCCEEDED', 'COMPENSATED', 'FAILED', 'CANCELLED', 'COMPENSATION_FAILED')), 0) AS p95_ms
                FROM workflow_run
                WHERE tenant_id = :tenantId
                """, new MapSqlParameterSource("tenantId", tenantId));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("totalRuns", ((Number) counts.get("total_runs")).longValue());
        out.put("activeRuns", ((Number) counts.get("active_runs")).longValue());
        out.put("succeededRuns", ((Number) counts.get("succeeded_runs")).longValue());
        out.put("failedRuns", ((Number) counts.get("failed_runs")).longValue());
        out.put("compensatedRuns", ((Number) counts.get("compensated_runs")).longValue());
        out.put("p95DurationMs", Math.round(((Number) counts.get("p95_ms")).doubleValue()));
        return out;
    }
}
