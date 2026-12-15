package io.chronos.core.event;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public record WorkflowEvent(
        UUID runId,
        long seq,
        WorkflowEventType type,
        Instant occurredAt,
        String nodeId,
        Map<String, Object> payload
) {
    public WorkflowEvent {
        Objects.requireNonNull(runId, "runId is required");
        if (seq < 1) {
            throw new IllegalArgumentException("seq must be >= 1");
        }
        Objects.requireNonNull(type, "event type is required");
        Objects.requireNonNull(occurredAt, "occurredAt is required");
        payload = payload == null ? Map.of() : Map.copyOf(payload);
    }
}
