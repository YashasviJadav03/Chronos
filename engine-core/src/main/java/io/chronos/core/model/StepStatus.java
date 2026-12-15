package io.chronos.core.model;

public enum StepStatus {
    BLOCKED,
    READY,
    LEASED,
    RETRY_WAIT,
    SUCCEEDED,
    FAILED,
    WAITING_SIGNAL,
    WAITING_TIMER,
    COMPENSATING,
    COMPENSATED,
    COMPENSATION_FAILED
}
