package io.chronos.core.state;

import io.chronos.core.model.RunStatus;
import io.chronos.core.model.StepStatus;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TransitionGuardTest {

    @Test
    void allowsValidRunAndStepTransitions() {
        assertDoesNotThrow(() -> TransitionGuard.assertRunTransition(RunStatus.PENDING, RunStatus.RUNNING));
        assertDoesNotThrow(() -> TransitionGuard.assertRunTransition(RunStatus.RUNNING, RunStatus.COMPENSATING));
        assertDoesNotThrow(() -> TransitionGuard.assertRunTransition(RunStatus.COMPENSATING, RunStatus.COMPENSATED));

        assertDoesNotThrow(() -> TransitionGuard.assertStepTransition(StepStatus.BLOCKED, StepStatus.READY));
        assertDoesNotThrow(() -> TransitionGuard.assertStepTransition(StepStatus.READY, StepStatus.LEASED));
        assertDoesNotThrow(() -> TransitionGuard.assertStepTransition(StepStatus.LEASED, StepStatus.RETRY_WAIT));
        assertDoesNotThrow(() -> TransitionGuard.assertStepTransition(StepStatus.RETRY_WAIT, StepStatus.READY));
    }

    @Test
    void rejectsTerminalReopenAndIllegalTransitions() {
        assertFalse(TransitionGuard.canTransitionRun(RunStatus.SUCCEEDED, RunStatus.RUNNING));
        assertFalse(TransitionGuard.canTransitionRun(RunStatus.COMPENSATED, RunStatus.RUNNING));
        assertFalse(TransitionGuard.canTransitionRun(RunStatus.FAILED, RunStatus.PENDING));
        assertTrue(RunStatus.SUCCEEDED.isTerminal());
        assertTrue(RunStatus.COMPENSATION_FAILED.isTerminal());

        assertThrows(InvalidTransitionException.class,
                () -> TransitionGuard.assertRunTransition(RunStatus.SUCCEEDED, RunStatus.RUNNING));
        assertThrows(InvalidTransitionException.class,
                () -> TransitionGuard.assertStepTransition(StepStatus.BLOCKED, StepStatus.SUCCEEDED));
    }
}
