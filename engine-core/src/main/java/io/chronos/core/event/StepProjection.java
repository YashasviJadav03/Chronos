package io.chronos.core.event;

import io.chronos.core.model.StepStatus;

import java.time.Instant;
import java.util.Map;

public record StepProjection(
        String nodeId,
        StepStatus status,
        int attempt,
        long fencingToken,
        String leaseOwner,
        Instant availableAt,
        Map<String, Object> result,
        String errorCode
) {
    public StepProjection {
        result = result == null ? Map.of() : Map.copyOf(result);
    }

    public static StepProjection initial(String nodeId) {
        return new StepProjection(nodeId, StepStatus.BLOCKED, 0, 0L, null, null, Map.of(), null);
    }

    public StepProjection withStatus(StepStatus newStatus) {
        return new StepProjection(nodeId, newStatus, attempt, fencingToken, leaseOwner, availableAt, result, errorCode);
    }
}
