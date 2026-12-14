package io.chronos.store.model;

import io.chronos.core.model.StepStatus;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record StoredStep(
        UUID id,
        UUID runId,
        String nodeId,
        String nodeType,
        String compensateType,
        Integer compensationOrder,
        StepStatus status,
        int attempt,
        int maxAttempts,
        int priority,
        Instant availableAt,
        Instant leaseUntil,
        String leaseOwner,
        long fencingToken,
        Map<String, Object> result,
        String errorCode,
        String effectKey,
        String compensationEffectKey
) {
}
