package io.chronos.store.model;

import io.chronos.core.model.WorkflowDefinition;

import java.time.Instant;
import java.util.UUID;

public record StoredDefinition(
        UUID id,
        UUID tenantId,
        String name,
        int version,
        WorkflowDefinition definition,
        Instant createdAt
) {
}
