package io.chronos.core.event;

import io.chronos.core.model.RunStatus;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public record RunProjection(
        UUID runId,
        RunStatus status,
        long lastSeq,
        Map<String, StepProjection> steps,
        Instant createdAt,
        Instant updatedAt
) {
    public RunProjection {
        steps = steps == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(steps));
    }

    public static RunProjection empty(UUID runId, List<String> nodeIds, Instant createdAt) {
        Map<String, StepProjection> initialSteps = new LinkedHashMap<>();
        for (String nodeId : nodeIds) {
            initialSteps.put(nodeId, StepProjection.initial(nodeId));
        }
        return new RunProjection(runId, RunStatus.PENDING, 0L, initialSteps, createdAt, createdAt);
    }
}
