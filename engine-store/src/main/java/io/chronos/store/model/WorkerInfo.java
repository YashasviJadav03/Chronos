package io.chronos.store.model;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public record WorkerInfo(
        String id,
        List<String> supportedTypes,
        Instant lastSeenAt,
        Map<String, Object> metadata
) {
}
