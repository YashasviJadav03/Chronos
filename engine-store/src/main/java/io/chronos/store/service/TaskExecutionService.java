package io.chronos.store.service;

import com.fasterxml.jackson.core.JsonPointer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.chronos.core.event.WorkflowEvent;
import io.chronos.core.event.WorkflowEventType;
import io.chronos.core.model.RetryPolicy;
import io.chronos.core.model.RunStatus;
import io.chronos.core.model.StepStatus;
import io.chronos.core.model.WorkflowDefinition;
import io.chronos.core.model.WorkflowNode;
import io.chronos.store.exception.ConflictingStateException;
import io.chronos.store.exception.ResourceNotFoundException;
import io.chronos.store.model.ClaimedTask;
import io.chronos.store.model.StoredStep;
import io.chronos.store.model.WorkerInfo;
import io.chronos.store.repository.JsonSupport;
import io.chronos.store.repository.StepRunRepository;
import io.chronos.store.repository.WorkflowEventRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;

@Service
public class TaskExecutionService {

    private final NamedParameterJdbcTemplate jdbc;
    private final StepRunRepository stepRepo;
    private final WorkflowEventRepository eventRepo;
    private final JsonSupport json;
    private final Clock clock;
    private final Duration leaseDuration;
    private final ObjectMapper pointerMapper = new ObjectMapper();

    public TaskExecutionService(
            NamedParameterJdbcTemplate jdbc,
            StepRunRepository stepRepo,
            WorkflowEventRepository eventRepo,
            JsonSupport json,
            Clock clock,
            @Value("${chronos.lease-seconds:30}") long leaseSeconds
    ) {
        this.jdbc = jdbc;
        this.stepRepo = stepRepo;
        this.eventRepo = eventRepo;
        this.json = json;
        this.clock = clock;
        this.leaseDuration = Duration.ofSeconds(leaseSeconds);
    }

    @Transactional
    public List<ClaimedTask> claimTasks(String workerId, List<String> types, int maxTasks) {
        if (workerId == null || workerId.isBlank()) {
            throw new IllegalArgumentException("workerId is required");
        }
        if (types == null || types.isEmpty()) {
            return List.of();
        }
        int limit = Math.max(1, Math.min(maxTasks, 50));
        Instant now = clock.instant();
        OffsetDateTime utcNow = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
        Instant leaseUntil = now.plus(leaseDuration);
        OffsetDateTime utcLeaseUntil = OffsetDateTime.ofInstant(leaseUntil, ZoneOffset.UTC);

        upsertWorker(workerId, types, utcNow);

        // Claim forward READY tasks with FOR UPDATE SKIP LOCKED
        String forwardSql = """
                SELECT sr.id, sr.run_id, false AS is_comp
                FROM step_run sr
                JOIN workflow_run wr ON wr.id = sr.run_id
                WHERE wr.status = 'RUNNING'
                  AND sr.status = 'READY'
                  AND sr.node_type IN (:types)
                  AND (sr.available_at IS NULL OR sr.available_at <= :now)
                ORDER BY sr.priority DESC, sr.available_at ASC NULLS FIRST
                LIMIT :limit
                FOR UPDATE OF sr SKIP LOCKED
                """;
        List<Map<String, Object>> candidates = new ArrayList<>(jdbc.queryForList(forwardSql, new MapSqlParameterSource()
                .addValue("types", types)
                .addValue("now", utcNow)
                .addValue("limit", limit)));

        if (candidates.size() < limit) {
            String compSql = """
                    SELECT sr.id, sr.run_id, true AS is_comp
                    FROM step_run sr
                    JOIN workflow_run wr ON wr.id = sr.run_id
                    WHERE wr.status = 'COMPENSATING'
                      AND sr.status = 'COMPENSATING'
                      AND sr.lease_owner IS NULL
                      AND sr.compensate_type IN (:types)
                      AND (sr.available_at IS NULL OR sr.available_at <= :now)
                      AND NOT EXISTS (
                          SELECT 1 FROM step_run inf
                          WHERE inf.run_id = sr.run_id AND inf.status = 'LEASED'
                      )
                      AND NOT EXISTS (
                          SELECT 1 FROM step_run higher
                          WHERE higher.run_id = sr.run_id
                            AND higher.status = 'COMPENSATING'
                            AND higher.compensation_order > sr.compensation_order
                      )
                    LIMIT :rem
                    FOR UPDATE OF sr SKIP LOCKED
                    """;
            candidates.addAll(jdbc.queryForList(compSql, new MapSqlParameterSource()
                    .addValue("types", types)
                    .addValue("now", utcNow)
                    .addValue("rem", limit - candidates.size())));
        }

        List<ClaimedTask> claimed = new ArrayList<>();
        for (Map<String, Object> row : candidates) {
            UUID stepId = (UUID) row.get("id");
            UUID runId = (UUID) row.get("run_id");
            boolean isComp = Boolean.TRUE.equals(row.get("is_comp"));

            RunHeader runHeader = lockRun(runId);
            StoredStep step = lockStep(stepId);

            if (!isComp) {
                if (runHeader.status() != RunStatus.RUNNING || step.status() != StepStatus.READY) {
                    continue;
                }
            } else {
                if (runHeader.status() != RunStatus.COMPENSATING
                        || step.status() != StepStatus.COMPENSATING
                        || step.leaseOwner() != null) {
                    continue;
                }
            }

            int nextAttempt = step.attempt() + 1;
            long nextFence = step.fencingToken() + 1;

            jdbc.update("""
                    UPDATE step_run
                    SET status = :status,
                        attempt = :attempt,
                        fencing_token = :fence,
                        lease_owner = :workerId,
                        lease_until = :leaseUntil
                    WHERE id = :stepId
                    """, new MapSqlParameterSource()
                    .addValue("status", isComp ? StepStatus.COMPENSATING.name() : StepStatus.LEASED.name())
                    .addValue("attempt", nextAttempt)
                    .addValue("fence", nextFence)
                    .addValue("workerId", workerId)
                    .addValue("leaseUntil", utcLeaseUntil)
                    .addValue("stepId", stepId));

            jdbc.update("""
                    INSERT INTO task_attempt (id, step_id, attempt_no, fence, worker_id, started_at, is_compensation)
                    VALUES (:id, :stepId, :attemptNo, :fence, :workerId, :startedAt, :isComp)
                    """, new MapSqlParameterSource()
                    .addValue("id", UUID.randomUUID())
                    .addValue("stepId", stepId)
                    .addValue("attemptNo", nextAttempt)
                    .addValue("fence", nextFence)
                    .addValue("workerId", workerId)
                    .addValue("startedAt", utcNow)
                    .addValue("isComp", isComp));

            long seq = runHeader.nextEventSeq();
            eventRepo.appendAll(List.of(new WorkflowEvent(
                    runId, seq, WorkflowEventType.STEP_LEASED, now, step.nodeId(),
                    Map.of("workerId", workerId, "fence", nextFence, "attempt", nextAttempt, "compensation", isComp)
            )));
            updateRunSeq(runId, seq + 1, runHeader.status(), utcNow);

            Map<String, Object> stepInput = resolveStepInput(runHeader.definition(), step.nodeId(), runHeader.inputJson());
            claimed.add(new ClaimedTask(
                    stepId,
                    runId,
                    step.nodeId(),
                    isComp ? step.compensateType() : step.nodeType(),
                    stepInput,
                    nextFence,
                    leaseUntil,
                    isComp ? step.compensationEffectKey() : step.effectKey()
            ));
        }
        return claimed;
    }

    @Transactional
    public void heartbeat(UUID stepId, long fence) {
        Instant now = clock.instant();
        OffsetDateTime utcNow = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
        OffsetDateTime utcLeaseUntil = OffsetDateTime.ofInstant(now.plus(leaseDuration), ZoneOffset.UTC);

        StoredStep step = lockStep(stepId);
        boolean activeForward = step.status() == StepStatus.LEASED;
        boolean activeComp = step.status() == StepStatus.COMPENSATING && step.leaseOwner() != null;
        if ((!activeForward && !activeComp) || step.fencingToken() != fence) {
            throw new ConflictingStateException("Stale or invalid fence for heartbeat on step " + stepId);
        }
        if (step.leaseUntil() != null && step.leaseUntil().isBefore(now)) {
            throw new ConflictingStateException("Lease already expired for step " + stepId);
        }

        jdbc.update("""
                UPDATE step_run
                SET lease_until = :leaseUntil
                WHERE id = :stepId AND fencing_token = :fence
                """, new MapSqlParameterSource()
                .addValue("leaseUntil", utcLeaseUntil)
                .addValue("stepId", stepId)
                .addValue("fence", fence));

        if (step.leaseOwner() != null) {
            jdbc.update("UPDATE worker SET last_seen_at = :now WHERE id = :id",
                    new MapSqlParameterSource("now", utcNow).addValue("id", step.leaseOwner()));
        }
    }

    @Transactional
    public Map<String, Object> completeTask(UUID stepId, long fence, Map<String, Object> result) {
        Instant now = clock.instant();
        OffsetDateTime utcNow = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
        Map<String, Object> safeResult = result == null ? Map.of() : result;

        UUID runId = findRunIdByStepId(stepId);
        RunHeader run = lockRun(runId);
        StoredStep step = lockStep(stepId);

        // Idempotent repeat completion with same fence and identical result
        if ((step.status() == StepStatus.SUCCEEDED || step.status() == StepStatus.COMPENSATED)
                && step.fencingToken() == fence) {
            String incomingHash = json.sha256Canonical(safeResult);
            String existingHash = json.sha256Canonical(step.result() == null ? Map.of() : step.result());
            if (incomingHash.equals(existingHash)) {
                return step.result() == null ? Map.of() : step.result();
            }
            throw new ConflictingStateException("Step already completed with different result");
        }

        boolean isComp = step.status() == StepStatus.COMPENSATING && step.leaseOwner() != null;
        boolean isForward = step.status() == StepStatus.LEASED;
        if ((!isForward && !isComp) || step.fencingToken() != fence) {
            throw new ConflictingStateException("Stale fence or step not leased: " + stepId);
        }
        if (step.leaseUntil() != null && step.leaseUntil().isBefore(now)) {
            throw new ConflictingStateException("Lease expired before completion for step " + stepId);
        }

        jdbc.update("""
                UPDATE task_attempt
                SET ended_at = :now, outcome = 'SUCCEEDED'
                WHERE step_id = :stepId AND attempt_no = :attempt
                """, new MapSqlParameterSource()
                .addValue("now", utcNow)
                .addValue("stepId", stepId)
                .addValue("attempt", step.attempt()));

        long seq = run.nextEventSeq();
        List<WorkflowEvent> events = new ArrayList<>();
        RunStatus nextRunStatus = run.status();

        if (isComp) {
            jdbc.update("""
                    UPDATE step_run
                    SET status = 'COMPENSATED',
                        lease_owner = NULL,
                        lease_until = NULL
                    WHERE id = :stepId
                    """, new MapSqlParameterSource("stepId", stepId));

            events.add(new WorkflowEvent(runId, seq++, WorkflowEventType.STEP_COMPENSATED, now, step.nodeId(), Map.of()));

            List<StoredStep> remainingComp = stepRepo.findByRunId(runId).stream()
                    .filter(s -> s.status() == StepStatus.COMPENSATING)
                    .toList();
            if (remainingComp.isEmpty()) {
                nextRunStatus = RunStatus.COMPENSATED;
                events.add(new WorkflowEvent(runId, seq++, WorkflowEventType.RUN_COMPENSATED, now, null, Map.of()));
            }
            eventRepo.appendAll(events);
            updateRunSeq(runId, seq, nextRunStatus, utcNow);
            return safeResult;
        }

        // Forward completion
        jdbc.update("""
                UPDATE step_run
                SET status = 'SUCCEEDED',
                    result_json = CAST(:resultJson AS jsonb),
                    lease_owner = NULL,
                    lease_until = NULL
                WHERE id = :stepId
                """, new MapSqlParameterSource()
                .addValue("resultJson", json.toJson(safeResult))
                .addValue("stepId", stepId));

        events.add(new WorkflowEvent(
                runId, seq++, WorkflowEventType.STEP_SUCCEEDED, now, step.nodeId(),
                Map.of("result", safeResult)
        ));

        if (run.status() == RunStatus.RUNNING) {
            OutcomeSeq outcome = unlockDownstreamAndMaybeComplete(run, seq, now, utcNow, events);
            seq = outcome.nextSeq();
            nextRunStatus = outcome.nextStatus();
        } else if (run.status() == RunStatus.COMPENSATING || run.status() == RunStatus.CANCEL_REQUESTED) {
            OutcomeSeq outcome = reconcileInFlight(run, seq, now, utcNow, events);
            seq = outcome.nextSeq();
            nextRunStatus = outcome.nextStatus();
        }

        eventRepo.appendAll(events);
        updateRunSeq(runId, seq, nextRunStatus, utcNow);
        return safeResult;
    }

    @Transactional
    public void failTask(UUID stepId, long fence, String errorCode, boolean retryable) {
        Instant now = clock.instant();
        OffsetDateTime utcNow = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);

        UUID runId = findRunIdByStepId(stepId);
        RunHeader run = lockRun(runId);
        StoredStep step = lockStep(stepId);

        boolean activeForward = step.status() == StepStatus.LEASED;
        boolean activeComp = step.status() == StepStatus.COMPENSATING && step.leaseOwner() != null;
        if ((!activeForward && !activeComp) || step.fencingToken() != fence) {
            throw new ConflictingStateException("Stale fence or step not leased: " + stepId);
        }

        jdbc.update("""
                UPDATE task_attempt
                SET ended_at = :now,
                    outcome = 'FAILED',
                    error_json = CAST(:errorJson AS jsonb)
                WHERE step_id = :stepId AND attempt_no = :attempt
                """, new MapSqlParameterSource()
                .addValue("now", utcNow)
                .addValue("errorJson", json.toJson(Map.of("errorCode", errorCode == null ? "UNKNOWN" : errorCode, "retryable", retryable)))
                .addValue("stepId", stepId)
                .addValue("attempt", step.attempt()));

        handleStepFailure(run, step, errorCode, retryable, now, utcNow);
    }

    @Transactional
    public int sweepExpiredLeasesAndRetries() {
        Instant now = clock.instant();
        OffsetDateTime utcNow = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
        int processed = 0;

        // 1. Expired forward or compensation leases
        List<Map<String, Object>> expired = jdbc.queryForList("""
                SELECT id, run_id
                FROM step_run
                WHERE (status = 'LEASED' OR (status = 'COMPENSATING' AND lease_owner IS NOT NULL))
                  AND lease_until <= :now
                LIMIT 50
                FOR UPDATE SKIP LOCKED
                """, new MapSqlParameterSource("now", utcNow));

        for (Map<String, Object> row : expired) {
            UUID stepId = (UUID) row.get("id");
            UUID runId = (UUID) row.get("run_id");
            RunHeader run = lockRun(runId);
            StoredStep step = lockStep(stepId);
            if (step.leaseUntil() == null || step.leaseUntil().isAfter(now)) {
                continue;
            }
            jdbc.update("""
                    UPDATE task_attempt
                    SET ended_at = :now, outcome = 'LEASE_EXPIRED'
                    WHERE step_id = :stepId AND attempt_no = :attempt AND ended_at IS NULL
                    """, new MapSqlParameterSource()
                    .addValue("now", utcNow)
                    .addValue("stepId", stepId)
                    .addValue("attempt", step.attempt()));

            handleStepFailure(run, step, "LEASE_EXPIRED", true, now, utcNow);
            processed++;
        }

        // 2. Due retries
        List<Map<String, Object>> dueRetries = jdbc.queryForList("""
                SELECT sr.id, sr.run_id
                FROM step_run sr
                JOIN workflow_run wr ON wr.id = sr.run_id
                WHERE wr.status = 'RUNNING' AND sr.status = 'RETRY_WAIT' AND sr.available_at <= :now
                LIMIT 50
                FOR UPDATE OF sr SKIP LOCKED
                """, new MapSqlParameterSource("now", utcNow));

        for (Map<String, Object> row : dueRetries) {
            UUID stepId = (UUID) row.get("id");
            UUID runId = (UUID) row.get("run_id");
            RunHeader run = lockRun(runId);
            if (run.status() != RunStatus.RUNNING) {
                continue;
            }
            StoredStep step = lockStep(stepId);
            if (step.status() != StepStatus.RETRY_WAIT) {
                continue;
            }
            jdbc.update("""
                    UPDATE step_run
                    SET status = 'READY', available_at = :now
                    WHERE id = :stepId
                    """, new MapSqlParameterSource("now", utcNow).addValue("stepId", stepId));

            long seq = run.nextEventSeq();
            eventRepo.appendAll(List.of(new WorkflowEvent(
                    runId, seq, WorkflowEventType.STEP_READY, now, step.nodeId(), Map.of()
            )));
            updateRunSeq(runId, seq + 1, run.status(), utcNow);
            processed++;
        }

        // 3. Due persisted timers
        List<Map<String, Object>> dueTimers = jdbc.queryForList("""
                SELECT id, run_id, node_id
                FROM timer
                WHERE fired_at IS NULL AND due_at <= :now
                LIMIT 50
                FOR UPDATE SKIP LOCKED
                """, new MapSqlParameterSource("now", utcNow));

        for (Map<String, Object> row : dueTimers) {
            UUID timerId = (UUID) row.get("id");
            UUID runId = (UUID) row.get("run_id");
            String nodeId = (String) row.get("node_id");

            RunHeader run = lockRun(runId);
            if (run.status() != RunStatus.RUNNING) {
                continue;
            }
            StoredStep step = lockStepByNode(runId, nodeId);
            if (step == null || step.status() != StepStatus.WAITING_TIMER) {
                continue;
            }

            jdbc.update("UPDATE timer SET fired_at = :now WHERE id = :id",
                    new MapSqlParameterSource("now", utcNow).addValue("id", timerId));
            jdbc.update("""
                    UPDATE step_run
                    SET status = 'SUCCEEDED', result_json = '{"timerFired":true}'::jsonb
                    WHERE id = :stepId
                    """, new MapSqlParameterSource("stepId", step.id()));

            long seq = run.nextEventSeq();
            List<WorkflowEvent> events = new ArrayList<>();
            events.add(new WorkflowEvent(runId, seq++, WorkflowEventType.TIMER_FIRED, now, nodeId, Map.of()));
            OutcomeSeq outcome = unlockDownstreamAndMaybeComplete(run, seq, now, utcNow, events);
            eventRepo.appendAll(events);
            updateRunSeq(runId, outcome.nextSeq(), outcome.nextStatus(), utcNow);
            processed++;
        }

        return processed;
    }

    OutcomeSeq unlockDownstreamAndMaybeComplete(
            RunHeader run,
            long seq,
            Instant now,
            OffsetDateTime utcNow,
            List<WorkflowEvent> events
    ) {
        List<StoredStep> allSteps = stepRepo.findByRunId(run.id());
        Set<String> succeededNodes = allSteps.stream()
                .filter(s -> s.status() == StepStatus.SUCCEEDED)
                .map(StoredStep::nodeId)
                .collect(Collectors.toSet());
        Map<String, WorkflowNode> nodeMap = run.definition().nodeMap();

        boolean changed;
        do {
            changed = false;
            for (StoredStep candidate : allSteps) {
                if (candidate.status() != StepStatus.BLOCKED) {
                    continue;
                }
                WorkflowNode node = nodeMap.get(candidate.nodeId());
                if (node != null && succeededNodes.containsAll(node.dependsOn())) {
                    if (node.isSignalWait()) {
                        // Check if signal already arrived before wait
                        Map<String, Object> preSignal = findSignalPayload(run.id(), node.signal());
                        if (preSignal != null) {
                            jdbc.update("""
                                    UPDATE step_run
                                    SET status = 'SUCCEEDED', result_json = CAST(:res AS jsonb)
                                    WHERE id = :id
                                    """, new MapSqlParameterSource()
                                    .addValue("res", json.toJson(preSignal))
                                    .addValue("id", candidate.id()));
                            events.add(new WorkflowEvent(run.id(), seq++, WorkflowEventType.STEP_WAITING_SIGNAL, now, candidate.nodeId(), Map.of()));
                            events.add(new WorkflowEvent(run.id(), seq++, WorkflowEventType.SIGNAL_RECEIVED, now, candidate.nodeId(), Map.of("result", preSignal)));
                            succeededNodes.add(candidate.nodeId());
                            changed = true;
                        } else {
                            jdbc.update("UPDATE step_run SET status = 'WAITING_SIGNAL' WHERE id = :id",
                                    new MapSqlParameterSource("id", candidate.id()));
                            events.add(new WorkflowEvent(run.id(), seq++, WorkflowEventType.STEP_WAITING_SIGNAL, now, candidate.nodeId(), Map.of()));
                        }
                    } else if (node.isTimerWait()) {
                        Instant dueAt = now.plusSeconds(node.timerSeconds() != null ? node.timerSeconds() : 1);
                        jdbc.update("UPDATE step_run SET status = 'WAITING_TIMER' WHERE id = :id",
                                new MapSqlParameterSource("id", candidate.id()));
                        jdbc.update("""
                                INSERT INTO timer (id, run_id, node_id, due_at)
                                VALUES (:id, :runId, :nodeId, :dueAt)
                                """, new MapSqlParameterSource()
                                .addValue("id", UUID.randomUUID())
                                .addValue("runId", run.id())
                                .addValue("nodeId", candidate.nodeId())
                                .addValue("dueAt", OffsetDateTime.ofInstant(dueAt, ZoneOffset.UTC)));
                        events.add(new WorkflowEvent(run.id(), seq++, WorkflowEventType.STEP_WAITING_TIMER, now, candidate.nodeId(), Map.of("dueAt", dueAt.toString())));
                    } else {
                        jdbc.update("UPDATE step_run SET status = 'READY', available_at = :now WHERE id = :id",
                                new MapSqlParameterSource("now", utcNow).addValue("id", candidate.id()));
                        events.add(new WorkflowEvent(run.id(), seq++, WorkflowEventType.STEP_READY, now, candidate.nodeId(), Map.of()));
                    }
                }
            }
            if (changed) {
                allSteps = stepRepo.findByRunId(run.id());
            }
        } while (changed);

        allSteps = stepRepo.findByRunId(run.id());
        boolean allSucceeded = allSteps.stream().allMatch(s -> s.status() == StepStatus.SUCCEEDED);
        RunStatus nextStatus = run.status();
        if (allSucceeded) {
            nextStatus = RunStatus.SUCCEEDED;
            events.add(new WorkflowEvent(run.id(), seq++, WorkflowEventType.RUN_SUCCEEDED, now, null, Map.of()));
        }
        return new OutcomeSeq(seq, nextStatus);
    }

    OutcomeSeq reconcileInFlight(
            RunHeader run,
            long seq,
            Instant now,
            OffsetDateTime utcNow,
            List<WorkflowEvent> events
    ) {
        List<StoredStep> allSteps = stepRepo.findByRunId(run.id());
        boolean anyLeased = allSteps.stream().anyMatch(s -> s.status() == StepStatus.LEASED);
        if (anyLeased) {
            return new OutcomeSeq(seq, run.status());
        }

        List<StoredStep> compensable = allSteps.stream()
                .filter(s -> s.status() == StepStatus.SUCCEEDED && s.compensateType() != null && !s.compensateType().isBlank())
                .sorted(Comparator.comparingInt((StoredStep s) -> s.compensationOrder() == null ? 0 : s.compensationOrder()).reversed())
                .toList();

        if (compensable.isEmpty()) {
            if (run.status() == RunStatus.CANCEL_REQUESTED) {
                events.add(new WorkflowEvent(run.id(), seq++, WorkflowEventType.RUN_CANCELLED, now, null, Map.of()));
                return new OutcomeSeq(seq, RunStatus.CANCELLED);
            }
            if (run.status() == RunStatus.COMPENSATING) {
                events.add(new WorkflowEvent(run.id(), seq++, WorkflowEventType.RUN_COMPENSATED, now, null, Map.of()));
                return new OutcomeSeq(seq, RunStatus.COMPENSATED);
            }
            events.add(new WorkflowEvent(run.id(), seq++, WorkflowEventType.RUN_FAILED, now, null, Map.of()));
            return new OutcomeSeq(seq, RunStatus.FAILED);
        }

        if (run.status() != RunStatus.COMPENSATING) {
            events.add(new WorkflowEvent(run.id(), seq++, WorkflowEventType.COMPENSATION_STARTED, now, null, Map.of()));
        }
        for (StoredStep s : compensable) {
            jdbc.update("""
                    UPDATE step_run
                    SET status = 'COMPENSATING',
                        attempt = 0,
                        available_at = :now,
                        lease_owner = NULL,
                        lease_until = NULL
                    WHERE id = :id
                    """, new MapSqlParameterSource("now", utcNow).addValue("id", s.id()));
            events.add(new WorkflowEvent(run.id(), seq++, WorkflowEventType.STEP_COMPENSATING, now, s.nodeId(), Map.of(
                    "compensateType", s.compensateType()
            )));
        }
        return new OutcomeSeq(seq, RunStatus.COMPENSATING);
    }

    public List<WorkerInfo> listWorkers() {
        return jdbc.query("""
                SELECT id, supported_types::text AS supported_types, last_seen_at, metadata::text AS metadata
                FROM worker
                ORDER BY last_seen_at DESC
                """, (rs, rowNum) -> {
            List<?> rawTypes = json.fromJson(rs.getString("supported_types"), List.class);
            List<String> types = rawTypes == null ? List.of() : rawTypes.stream().map(Object::toString).toList();
            return new WorkerInfo(
                    rs.getString("id"),
                    types,
                    rs.getObject("last_seen_at", OffsetDateTime.class).toInstant(),
                    json.toMap(rs.getString("metadata"))
            );
        });
    }

    private void handleStepFailure(
            RunHeader run,
            StoredStep step,
            String errorCode,
            boolean retryable,
            Instant now,
            OffsetDateTime utcNow
    ) {
        long seq = run.nextEventSeq();
        List<WorkflowEvent> events = new ArrayList<>();
        RunStatus nextRunStatus = run.status();

        if (step.status() == StepStatus.COMPENSATING) {
            if (retryable && step.attempt() < step.maxAttempts()) {
                RetryPolicy policy = RetryPolicy.DEFAULT;
                Instant availableAt = policy.computeAvailableAt(now, step.attempt(), ThreadLocalRandom.current().nextDouble());
                jdbc.update("""
                        UPDATE step_run
                        SET available_at = :availableAt,
                            lease_owner = NULL,
                            lease_until = NULL,
                            error_code = :errorCode
                        WHERE id = :stepId
                        """, new MapSqlParameterSource()
                        .addValue("availableAt", OffsetDateTime.ofInstant(availableAt, ZoneOffset.UTC))
                        .addValue("errorCode", errorCode)
                        .addValue("stepId", step.id()));
                events.add(new WorkflowEvent(run.id(), seq++, WorkflowEventType.STEP_RETRY_SCHEDULED, now, step.nodeId(),
                        Map.of("errorCode", errorCode == null ? "UNKNOWN" : errorCode, "compensation", true)));
            } else {
                jdbc.update("""
                        UPDATE step_run
                        SET status = 'COMPENSATION_FAILED',
                            lease_owner = NULL,
                            lease_until = NULL,
                            error_code = :errorCode
                        WHERE id = :stepId
                        """, new MapSqlParameterSource().addValue("errorCode", errorCode).addValue("stepId", step.id()));
                events.add(new WorkflowEvent(run.id(), seq++, WorkflowEventType.STEP_COMPENSATION_FAILED, now, step.nodeId(),
                        Map.of("errorCode", errorCode == null ? "UNKNOWN" : errorCode)));
                nextRunStatus = RunStatus.COMPENSATION_FAILED;
                events.add(new WorkflowEvent(run.id(), seq++, WorkflowEventType.RUN_COMPENSATION_FAILED, now, null,
                        Map.of("failedNode", step.nodeId(), "errorCode", errorCode == null ? "UNKNOWN" : errorCode)));
            }
            eventRepo.appendAll(events);
            updateRunSeq(run.id(), seq, nextRunStatus, utcNow);
            return;
        }

        if (retryable && step.attempt() < step.maxAttempts()) {
            WorkflowNode node = run.definition().findNode(step.nodeId()).orElse(null);
            RetryPolicy policy = node != null ? node.effectiveRetryPolicy() : RetryPolicy.DEFAULT;
            Instant availableAt = policy.computeAvailableAt(now, step.attempt(), ThreadLocalRandom.current().nextDouble());

            jdbc.update("""
                    UPDATE step_run
                    SET status = 'RETRY_WAIT',
                        available_at = :availableAt,
                        lease_owner = NULL,
                        lease_until = NULL,
                        error_code = :errorCode
                    WHERE id = :stepId
                    """, new MapSqlParameterSource()
                    .addValue("availableAt", OffsetDateTime.ofInstant(availableAt, ZoneOffset.UTC))
                    .addValue("errorCode", errorCode)
                    .addValue("stepId", step.id()));

            events.add(new WorkflowEvent(
                    run.id(), seq++, WorkflowEventType.STEP_RETRY_SCHEDULED, now, step.nodeId(),
                    Map.of("errorCode", errorCode == null ? "UNKNOWN" : errorCode, "availableAt", availableAt.toString())
            ));
        } else {
            jdbc.update("""
                    UPDATE step_run
                    SET status = 'FAILED',
                        lease_owner = NULL,
                        lease_until = NULL,
                        error_code = :errorCode
                    WHERE id = :stepId
                    """, new MapSqlParameterSource()
                    .addValue("errorCode", errorCode)
                    .addValue("stepId", step.id()));

            events.add(new WorkflowEvent(
                    run.id(), seq++, WorkflowEventType.STEP_FAILED, now, step.nodeId(),
                    Map.of("errorCode", errorCode == null ? "UNKNOWN" : errorCode)
            ));

            if (run.status() == RunStatus.RUNNING || run.status() == RunStatus.CANCEL_REQUESTED || run.status() == RunStatus.COMPENSATING) {
                List<StoredStep> allSteps = stepRepo.findByRunId(run.id());
                boolean hasCompensable = allSteps.stream()
                        .anyMatch(s -> s.status() == StepStatus.SUCCEEDED && s.compensateType() != null && !s.compensateType().isBlank());
                boolean hasLeased = allSteps.stream().anyMatch(s -> s.status() == StepStatus.LEASED);
                if (hasCompensable || hasLeased) {
                    if (run.status() != RunStatus.COMPENSATING) {
                        events.add(new WorkflowEvent(run.id(), seq++, WorkflowEventType.COMPENSATION_STARTED, now, null, Map.of(
                                "reason", step.nodeId() + ":" + (errorCode == null ? "UNKNOWN" : errorCode)
                        )));
                        run = new RunHeader(run.id(), RunStatus.COMPENSATING, seq, run.inputJson(), run.definition());
                    }
                    OutcomeSeq outcome = reconcileInFlight(run, seq, now, utcNow, events);
                    seq = outcome.nextSeq();
                    nextRunStatus = outcome.nextStatus();
                } else {
                    nextRunStatus = RunStatus.FAILED;
                    events.add(new WorkflowEvent(run.id(), seq++, WorkflowEventType.RUN_FAILED, now, null, Map.of(
                            "failedNode", step.nodeId(),
                            "errorCode", errorCode == null ? "UNKNOWN" : errorCode
                    )));
                }
            }
        }

        eventRepo.appendAll(events);
        updateRunSeq(run.id(), seq, nextRunStatus, utcNow);
    }

    private Map<String, Object> findSignalPayload(UUID runId, String signalName) {
        List<String> rows = jdbc.queryForList("""
                SELECT payload_json::text FROM signal
                WHERE run_id = :runId AND signal_name = :signalName
                ORDER BY received_at ASC
                LIMIT 1
                """, new MapSqlParameterSource("runId", runId).addValue("signalName", signalName), String.class);
        return rows.isEmpty() ? null : json.toMap(rows.get(0));
    }

    private void upsertWorker(String workerId, List<String> types, OffsetDateTime utcNow) {
        jdbc.update("""
                INSERT INTO worker (id, supported_types, last_seen_at, metadata)
                VALUES (:id, CAST(:types AS jsonb), :now, '{}'::jsonb)
                ON CONFLICT (id) DO UPDATE
                SET supported_types = EXCLUDED.supported_types,
                    last_seen_at = EXCLUDED.last_seen_at
                """, new MapSqlParameterSource()
                .addValue("id", workerId)
                .addValue("types", json.toJson(types))
                .addValue("now", utcNow));
    }

    private UUID findRunIdByStepId(UUID stepId) {
        List<UUID> ids = jdbc.queryForList("SELECT run_id FROM step_run WHERE id = :id",
                new MapSqlParameterSource("id", stepId), UUID.class);
        if (ids.isEmpty()) {
            throw new ResourceNotFoundException("Step not found: " + stepId);
        }
        return ids.get(0);
    }

    RunHeader lockRun(UUID runId) {
        List<RunHeader> rows = jdbc.query("""
                SELECT wr.id, wr.status, wr.next_event_seq, wr.input_json::text AS input_json,
                       wd.graph_json::text AS graph_json
                FROM workflow_run wr
                JOIN workflow_definition wd ON wd.id = wr.definition_id
                WHERE wr.id = :runId
                FOR UPDATE OF wr
                """, new MapSqlParameterSource("runId", runId), (rs, rowNum) -> new RunHeader(
                rs.getObject("id", UUID.class),
                RunStatus.valueOf(rs.getString("status")),
                rs.getLong("next_event_seq"),
                rs.getString("input_json"),
                json.fromJson(rs.getString("graph_json"), WorkflowDefinition.class)
        ));
        if (rows.isEmpty()) {
            throw new ResourceNotFoundException("Run not found: " + runId);
        }
        return rows.get(0);
    }

    StoredStep lockStep(UUID stepId) {
        List<StoredStep> rows = jdbc.query("""
                SELECT id, run_id, node_id, node_type, compensate_type, compensation_order,
                       status, attempt, max_attempts, priority,
                       available_at, lease_until, lease_owner, fencing_token,
                       result_json::text AS result_json, error_code, effect_key, compensation_effect_key
                FROM step_run
                WHERE id = :id
                FOR UPDATE
                """, new MapSqlParameterSource("id", stepId), (rs, rowNum) -> mapStep(rs));
        if (rows.isEmpty()) {
            throw new ResourceNotFoundException("Step not found: " + stepId);
        }
        return rows.get(0);
    }

    private StoredStep lockStepByNode(UUID runId, String nodeId) {
        List<StoredStep> rows = jdbc.query("""
                SELECT id, run_id, node_id, node_type, compensate_type, compensation_order,
                       status, attempt, max_attempts, priority,
                       available_at, lease_until, lease_owner, fencing_token,
                       result_json::text AS result_json, error_code, effect_key, compensation_effect_key
                FROM step_run
                WHERE run_id = :runId AND node_id = :nodeId
                FOR UPDATE
                """, new MapSqlParameterSource("runId", runId).addValue("nodeId", nodeId), (rs, rowNum) -> mapStep(rs));
        return rows.isEmpty() ? null : rows.get(0);
    }

    private StoredStep mapStep(java.sql.ResultSet rs) throws java.sql.SQLException {
        OffsetDateTime availableAt = rs.getObject("available_at", OffsetDateTime.class);
        OffsetDateTime leaseUntil = rs.getObject("lease_until", OffsetDateTime.class);
        String resultStr = rs.getString("result_json");
        return new StoredStep(
                rs.getObject("id", UUID.class),
                rs.getObject("run_id", UUID.class),
                rs.getString("node_id"),
                rs.getString("node_type"),
                rs.getString("compensate_type"),
                rs.getObject("compensation_order", Integer.class),
                StepStatus.valueOf(rs.getString("status")),
                rs.getInt("attempt"),
                rs.getInt("max_attempts"),
                rs.getInt("priority"),
                availableAt == null ? null : availableAt.toInstant(),
                leaseUntil == null ? null : leaseUntil.toInstant(),
                rs.getString("lease_owner"),
                rs.getLong("fencing_token"),
                resultStr == null ? null : json.toMap(resultStr),
                rs.getString("error_code"),
                rs.getString("effect_key"),
                rs.getString("compensation_effect_key")
        );
    }

    void updateRunSeq(UUID runId, long nextSeq, RunStatus status, OffsetDateTime utcNow) {
        jdbc.update("""
                UPDATE workflow_run
                SET next_event_seq = :nextSeq,
                    status = :status,
                    updated_at = :now,
                    version = version + 1
                WHERE id = :runId
                """, new MapSqlParameterSource()
                .addValue("nextSeq", nextSeq)
                .addValue("status", status.name())
                .addValue("now", utcNow)
                .addValue("runId", runId));
    }

    private Map<String, Object> resolveStepInput(WorkflowDefinition def, String nodeId, String inputJson) {
        Map<String, Object> runInput = json.toMap(inputJson);
        WorkflowNode node = def.findNode(nodeId).orElse(null);
        if (node == null || node.inputMapping().isEmpty()) {
            return runInput;
        }
        try {
            JsonNode root = pointerMapper.readTree(inputJson);
            Map<String, Object> mapped = new LinkedHashMap<>();
            for (Map.Entry<String, String> entry : node.inputMapping().entrySet()) {
                JsonNode val = root.at(JsonPointer.compile(entry.getValue()));
                if (!val.isMissingNode()) {
                    mapped.put(entry.getKey(), pointerMapper.treeToValue(val, Object.class));
                }
            }
            return mapped;
        } catch (Exception e) {
            return runInput;
        }
    }

    record RunHeader(
            UUID id,
            RunStatus status,
            long nextEventSeq,
            String inputJson,
            WorkflowDefinition definition
    ) {
    }

    record OutcomeSeq(long nextSeq, RunStatus nextStatus) {
    }
}
