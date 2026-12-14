package io.chronos.store.service;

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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class WorkflowRunService {

    private final WorkflowDefinitionRepository definitionRepo;
    private final WorkflowRunRepository runRepo;
    private final StepRunRepository stepRepo;
    private final WorkflowEventRepository eventRepo;
    private final JsonSupport json;

    public WorkflowRunService(
            WorkflowDefinitionRepository definitionRepo,
            WorkflowRunRepository runRepo,
            StepRunRepository stepRepo,
            WorkflowEventRepository eventRepo,
            JsonSupport json
    ) {
        this.definitionRepo = definitionRepo;
        this.runRepo = runRepo;
        this.stepRepo = stepRepo;
        this.eventRepo = eventRepo;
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

        List<StoredStep> steps = new ArrayList<>();
        List<WorkflowEvent> events = new ArrayList<>();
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
                events.add(new WorkflowEvent(runId, seq++, WorkflowEventType.STEP_WAITING_TIMER, now, node.id(), Map.of()));
            } else {
                status = StepStatus.READY;
                events.add(new WorkflowEvent(runId, seq++, WorkflowEventType.STEP_READY, now, node.id(), Map.of()));
            }

            steps.add(new StoredStep(
                    UUID.randomUUID(),
                    runId,
                    node.id(),
                    node.type(),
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
                    runId + ":" + node.id() + ":forward"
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
}
