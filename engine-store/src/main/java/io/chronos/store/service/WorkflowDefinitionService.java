package io.chronos.store.service;

import io.chronos.core.dag.DagValidator;
import io.chronos.core.model.WorkflowDefinition;
import io.chronos.store.model.StoredDefinition;
import io.chronos.store.repository.WorkflowDefinitionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
public class WorkflowDefinitionService {

    private final WorkflowDefinitionRepository repository;
    private final DagValidator validator = new DagValidator();

    public WorkflowDefinitionService(WorkflowDefinitionRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public StoredDefinition register(UUID tenantId, WorkflowDefinition definition) {
        validator.validateAndSort(definition);
        return repository.insert(UUID.randomUUID(), tenantId, definition, Instant.now());
    }

    @Transactional(readOnly = true)
    public java.util.List<StoredDefinition> list(UUID tenantId) {
        return repository.listByTenant(tenantId);
    }

    @Transactional(readOnly = true)
    public StoredDefinition getById(UUID tenantId, UUID id) {
        return repository.findById(tenantId, id)
                .orElseThrow(() -> new io.chronos.store.exception.ResourceNotFoundException("Definition not found: " + id));
    }
}
