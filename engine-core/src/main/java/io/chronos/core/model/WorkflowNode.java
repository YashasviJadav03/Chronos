package io.chronos.core.model;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public record WorkflowNode(
        String id,
        String type,
        List<String> dependsOn,
        String compensate,
        String signal,
        Integer timerSeconds,
        Integer timeoutSeconds,
        int priority,
        RetryPolicy retryPolicy,
        Map<String, String> inputMapping
) {
    public WorkflowNode {
        Objects.requireNonNull(id, "node id is required");
        Objects.requireNonNull(type, "node type is required");
        dependsOn = dependsOn == null ? List.of() : List.copyOf(dependsOn);
        inputMapping = inputMapping == null ? Map.of() : Map.copyOf(inputMapping);
    }

    public RetryPolicy effectiveRetryPolicy() {
        return retryPolicy != null ? retryPolicy : RetryPolicy.DEFAULT;
    }

    public boolean isSignalWait() {
        return "signal.wait".equals(type);
    }

    public boolean isTimerWait() {
        return "timer.wait".equals(type);
    }
}
