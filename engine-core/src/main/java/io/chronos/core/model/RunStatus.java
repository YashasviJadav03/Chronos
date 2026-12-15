package io.chronos.core.model;

public enum RunStatus {
    PENDING(false),
    RUNNING(false),
    SUCCEEDED(true),
    COMPENSATING(false),
    COMPENSATED(true),
    COMPENSATION_FAILED(true),
    FAILED(true),
    CANCEL_REQUESTED(false),
    CANCELLED(true);

    private final boolean terminal;

    RunStatus(boolean terminal) {
        this.terminal = terminal;
    }

    public boolean isTerminal() {
        return terminal;
    }
}
