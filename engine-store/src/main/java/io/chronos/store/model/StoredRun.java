package io.chronos.store.model;

import io.chronos.core.model.RunStatus;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record StoredRun(
        UUID id,
        UUID tenantId,
        UUID definitionId,
        RunStatus status,
        String startKey,
        String requestHash,
        Map<String, Object> input,
        Map<String, Object> output,
        long nextEventSeq,
        Instant createdAt,
        Instant updatedAt,
        long version
) {
}
