package io.chronos.store.model;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record ClaimedTask(
        UUID stepId,
        UUID runId,
        String nodeId,
        String nodeType,
        Map<String, Object> input,
        long fence,
        Instant leaseUntil,
        String effectKey
) {
}
