package io.chronos.core.state;

import io.chronos.core.model.RunStatus;
import io.chronos.core.model.StepStatus;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Enforces legal state transitions for workflow runs and steps.
 */
public final class TransitionGuard {

    private static final Map<RunStatus, Set<RunStatus>> RUN_TRANSITIONS = new EnumMap<>(RunStatus.class);
    private static final Map<StepStatus, Set<StepStatus>> STEP_TRANSITIONS = new EnumMap<>(StepStatus.class);

    static {
        RUN_TRANSITIONS.put(RunStatus.PENDING, EnumSet.of(RunStatus.RUNNING, RunStatus.CANCEL_REQUESTED));
        RUN_TRANSITIONS.put(RunStatus.RUNNING, EnumSet.of(
                RunStatus.SUCCEEDED,
                RunStatus.COMPENSATING,
                RunStatus.FAILED,
                RunStatus.CANCEL_REQUESTED
        ));
        RUN_TRANSITIONS.put(RunStatus.CANCEL_REQUESTED, EnumSet.of(RunStatus.CANCELLED, RunStatus.COMPENSATING));
        RUN_TRANSITIONS.put(RunStatus.COMPENSATING, EnumSet.of(RunStatus.COMPENSATED, RunStatus.COMPENSATION_FAILED));
        RUN_TRANSITIONS.put(RunStatus.SUCCEEDED, EnumSet.noneOf(RunStatus.class));
        RUN_TRANSITIONS.put(RunStatus.COMPENSATED, EnumSet.noneOf(RunStatus.class));
        RUN_TRANSITIONS.put(RunStatus.COMPENSATION_FAILED, EnumSet.noneOf(RunStatus.class));
        RUN_TRANSITIONS.put(RunStatus.FAILED, EnumSet.noneOf(RunStatus.class));
        RUN_TRANSITIONS.put(RunStatus.CANCELLED, EnumSet.noneOf(RunStatus.class));

        STEP_TRANSITIONS.put(StepStatus.BLOCKED, EnumSet.of(
                StepStatus.READY,
                StepStatus.WAITING_SIGNAL,
                StepStatus.WAITING_TIMER
        ));
        STEP_TRANSITIONS.put(StepStatus.WAITING_SIGNAL, EnumSet.of(
                StepStatus.SUCCEEDED,
                StepStatus.FAILED,
                StepStatus.COMPENSATING
        ));
        STEP_TRANSITIONS.put(StepStatus.WAITING_TIMER, EnumSet.of(
                StepStatus.SUCCEEDED,
                StepStatus.FAILED,
                StepStatus.COMPENSATING
        ));
        STEP_TRANSITIONS.put(StepStatus.READY, EnumSet.of(StepStatus.LEASED));
        STEP_TRANSITIONS.put(StepStatus.LEASED, EnumSet.of(
                StepStatus.SUCCEEDED,
                StepStatus.RETRY_WAIT,
                StepStatus.FAILED
        ));
        STEP_TRANSITIONS.put(StepStatus.RETRY_WAIT, EnumSet.of(StepStatus.READY, StepStatus.FAILED));
        STEP_TRANSITIONS.put(StepStatus.SUCCEEDED, EnumSet.of(StepStatus.COMPENSATING));
        STEP_TRANSITIONS.put(StepStatus.COMPENSATING, EnumSet.of(
                StepStatus.COMPENSATED,
                StepStatus.COMPENSATION_FAILED
        ));
        STEP_TRANSITIONS.put(StepStatus.FAILED, EnumSet.noneOf(StepStatus.class));
        STEP_TRANSITIONS.put(StepStatus.COMPENSATED, EnumSet.noneOf(StepStatus.class));
        STEP_TRANSITIONS.put(StepStatus.COMPENSATION_FAILED, EnumSet.noneOf(StepStatus.class));
    }

    private TransitionGuard() {
    }

    public static boolean canTransitionRun(RunStatus from, RunStatus to) {
        return RUN_TRANSITIONS.getOrDefault(from, Set.of()).contains(to);
    }

    public static void assertRunTransition(RunStatus from, RunStatus to) {
        if (!canTransitionRun(from, to)) {
            throw new InvalidTransitionException("Illegal run transition: " + from + " -> " + to);
        }
    }

    public static boolean canTransitionStep(StepStatus from, StepStatus to) {
        return STEP_TRANSITIONS.getOrDefault(from, Set.of()).contains(to);
    }

    public static void assertStepTransition(StepStatus from, StepStatus to) {
        if (!canTransitionStep(from, to)) {
            throw new InvalidTransitionException("Illegal step transition: " + from + " -> " + to);
        }
    }
}
