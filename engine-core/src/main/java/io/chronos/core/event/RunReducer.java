package io.chronos.core.event;

import io.chronos.core.model.RunStatus;
import io.chronos.core.model.StepStatus;
import io.chronos.core.state.TransitionGuard;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Pure deterministic event reducer that folds workflow events into a RunProjection.
 */
public final class RunReducer {

    private RunReducer() {
    }

    public static RunProjection reduce(RunProjection initial, List<WorkflowEvent> events) {
        Objects.requireNonNull(initial, "initial projection is required");
        Objects.requireNonNull(events, "events must not be null");
        RunProjection current = initial;
        for (WorkflowEvent event : events) {
            current = apply(current, event);
        }
        return current;
    }

    @SuppressWarnings("unchecked")
    public static RunProjection apply(RunProjection state, WorkflowEvent event) {
        Objects.requireNonNull(state, "state is required");
        Objects.requireNonNull(event, "event is required");

        if (!state.runId().equals(event.runId())) {
            throw new IllegalArgumentException("Event runId " + event.runId() + " does not match " + state.runId());
        }
        long expectedSeq = state.lastSeq() + 1;
        if (event.seq() != expectedSeq) {
            throw new IllegalStateException("Non-contiguous event seq: expected " + expectedSeq + " but got " + event.seq());
        }

        RunStatus nextRunStatus = state.status();
        Map<String, StepProjection> nextSteps = new LinkedHashMap<>(state.steps());

        switch (event.type()) {
            case RUN_CREATED -> {
                // Initial creation event; status remains PENDING
            }
            case RUN_STARTED -> {
                TransitionGuard.assertRunTransition(state.status(), RunStatus.RUNNING);
                nextRunStatus = RunStatus.RUNNING;
            }
            case STEP_READY -> {
                StepProjection step = requireStep(nextSteps, event.nodeId());
                TransitionGuard.assertStepTransition(step.status(), StepStatus.READY);
                nextSteps.put(step.nodeId(), new StepProjection(
                        step.nodeId(), StepStatus.READY, step.attempt(), step.fencingToken(),
                        null, event.occurredAt(), step.result(), null));
            }
            case STEP_WAITING_SIGNAL -> {
                StepProjection step = requireStep(nextSteps, event.nodeId());
                TransitionGuard.assertStepTransition(step.status(), StepStatus.WAITING_SIGNAL);
                nextSteps.put(step.nodeId(), step.withStatus(StepStatus.WAITING_SIGNAL));
            }
            case STEP_WAITING_TIMER -> {
                StepProjection step = requireStep(nextSteps, event.nodeId());
                TransitionGuard.assertStepTransition(step.status(), StepStatus.WAITING_TIMER);
                nextSteps.put(step.nodeId(), step.withStatus(StepStatus.WAITING_TIMER));
            }
            case STEP_LEASED -> {
                StepProjection step = requireStep(nextSteps, event.nodeId());
                boolean isComp = Boolean.TRUE.equals(event.payload().get("compensation"));
                StepStatus nextStepStatus = isComp ? StepStatus.COMPENSATING : StepStatus.LEASED;
                if (isComp) {
                    if (step.status() != StepStatus.COMPENSATING) {
                        TransitionGuard.assertStepTransition(step.status(), StepStatus.COMPENSATING);
                    }
                } else {
                    TransitionGuard.assertStepTransition(step.status(), StepStatus.LEASED);
                }
                long fence = numberPayload(event.payload(), "fence", step.fencingToken() + 1);
                int attempt = (int) numberPayload(event.payload(), "attempt", step.attempt() + 1);
                String workerId = stringPayload(event.payload(), "workerId");
                nextSteps.put(step.nodeId(), new StepProjection(
                        step.nodeId(), nextStepStatus, attempt, fence,
                        workerId, step.availableAt(), step.result(), null));
            }
            case STEP_SUCCEEDED, SIGNAL_RECEIVED, TIMER_FIRED -> {
                StepProjection step = requireStep(nextSteps, event.nodeId());
                TransitionGuard.assertStepTransition(step.status(), StepStatus.SUCCEEDED);
                Object resultObj = event.payload().get("result");
                Map<String, Object> result = resultObj instanceof Map<?, ?> m
                        ? (Map<String, Object>) m
                        : Map.of();
                nextSteps.put(step.nodeId(), new StepProjection(
                        step.nodeId(), StepStatus.SUCCEEDED, step.attempt(), step.fencingToken(),
                        null, step.availableAt(), result, null));
            }
            case STEP_RETRY_SCHEDULED -> {
                StepProjection step = requireStep(nextSteps, event.nodeId());
                boolean isComp = Boolean.TRUE.equals(event.payload().get("compensation"));
                StepStatus nextStepStatus = isComp ? StepStatus.COMPENSATING : StepStatus.RETRY_WAIT;
                if (!isComp) {
                    TransitionGuard.assertStepTransition(step.status(), StepStatus.RETRY_WAIT);
                }
                Instant availableAt = instantPayload(event.payload(), "availableAt", event.occurredAt());
                String errorCode = stringPayload(event.payload(), "errorCode");
                nextSteps.put(step.nodeId(), new StepProjection(
                        step.nodeId(), nextStepStatus, step.attempt(), step.fencingToken(),
                        null, availableAt, step.result(), errorCode));
            }
            case STEP_FAILED -> {
                StepProjection step = requireStep(nextSteps, event.nodeId());
                TransitionGuard.assertStepTransition(step.status(), StepStatus.FAILED);
                String errorCode = stringPayload(event.payload(), "errorCode");
                nextSteps.put(step.nodeId(), new StepProjection(
                        step.nodeId(), StepStatus.FAILED, step.attempt(), step.fencingToken(),
                        null, step.availableAt(), step.result(), errorCode));
            }
            case CANCEL_REQUESTED -> {
                TransitionGuard.assertRunTransition(state.status(), RunStatus.CANCEL_REQUESTED);
                nextRunStatus = RunStatus.CANCEL_REQUESTED;
            }
            case RUN_CANCELLED -> {
                TransitionGuard.assertRunTransition(state.status(), RunStatus.CANCELLED);
                nextRunStatus = RunStatus.CANCELLED;
            }
            case COMPENSATION_STARTED -> {
                TransitionGuard.assertRunTransition(state.status(), RunStatus.COMPENSATING);
                nextRunStatus = RunStatus.COMPENSATING;
            }
            case STEP_COMPENSATING -> {
                StepProjection step = requireStep(nextSteps, event.nodeId());
                TransitionGuard.assertStepTransition(step.status(), StepStatus.COMPENSATING);
                nextSteps.put(step.nodeId(), step.withStatus(StepStatus.COMPENSATING));
            }
            case STEP_COMPENSATED -> {
                StepProjection step = requireStep(nextSteps, event.nodeId());
                TransitionGuard.assertStepTransition(step.status(), StepStatus.COMPENSATED);
                nextSteps.put(step.nodeId(), step.withStatus(StepStatus.COMPENSATED));
            }
            case STEP_COMPENSATION_FAILED -> {
                StepProjection step = requireStep(nextSteps, event.nodeId());
                TransitionGuard.assertStepTransition(step.status(), StepStatus.COMPENSATION_FAILED);
                String errorCode = stringPayload(event.payload(), "errorCode");
                nextSteps.put(step.nodeId(), new StepProjection(
                        step.nodeId(), StepStatus.COMPENSATION_FAILED, step.attempt(), step.fencingToken(),
                        null, step.availableAt(), step.result(), errorCode));
            }
            case RUN_SUCCEEDED -> {
                TransitionGuard.assertRunTransition(state.status(), RunStatus.SUCCEEDED);
                nextRunStatus = RunStatus.SUCCEEDED;
            }
            case RUN_FAILED -> {
                TransitionGuard.assertRunTransition(state.status(), RunStatus.FAILED);
                nextRunStatus = RunStatus.FAILED;
            }
            case RUN_COMPENSATED -> {
                TransitionGuard.assertRunTransition(state.status(), RunStatus.COMPENSATED);
                nextRunStatus = RunStatus.COMPENSATED;
            }
            case RUN_COMPENSATION_FAILED -> {
                TransitionGuard.assertRunTransition(state.status(), RunStatus.COMPENSATION_FAILED);
                nextRunStatus = RunStatus.COMPENSATION_FAILED;
            }
        }

        return new RunProjection(
                state.runId(),
                nextRunStatus,
                event.seq(),
                nextSteps,
                state.createdAt(),
                event.occurredAt()
        );
    }

    private static StepProjection requireStep(Map<String, StepProjection> steps, String nodeId) {
        if (nodeId == null || !steps.containsKey(nodeId)) {
            throw new IllegalArgumentException("Unknown step nodeId in event: " + nodeId);
        }
        return steps.get(nodeId);
    }

    private static long numberPayload(Map<String, Object> payload, String key, long defaultValue) {
        Object val = payload.get(key);
        if (val instanceof Number n) {
            return n.longValue();
        }
        return defaultValue;
    }

    private static String stringPayload(Map<String, Object> payload, String key) {
        Object val = payload.get(key);
        return val != null ? val.toString() : null;
    }

    private static Instant instantPayload(Map<String, Object> payload, String key, Instant fallback) {
        Object val = payload.get(key);
        if (val instanceof Instant i) {
            return i;
        }
        if (val instanceof String s) {
            return Instant.parse(s);
        }
        return fallback;
    }
}
