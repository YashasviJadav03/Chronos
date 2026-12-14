package io.chronos.api.controller;

import io.chronos.api.security.AuthPrincipal;
import io.chronos.api.security.SecurityFilter;
import io.chronos.core.model.WorkflowDefinition;
import io.chronos.store.model.StoredDefinition;
import io.chronos.store.service.WorkflowDefinitionService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/definitions")
public class WorkflowDefinitionController {

    public static final UUID DEFAULT_TENANT_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");

    private final WorkflowDefinitionService service;

    public WorkflowDefinitionController(WorkflowDefinitionService service) {
        this.service = service;
    }

    @GetMapping
    public List<StoredDefinition> list(
            HttpServletRequest req,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID tenantId
    ) {
        return service.list(resolveTenant(req, tenantId));
    }

    @GetMapping("/{id}")
    public StoredDefinition getById(
            HttpServletRequest req,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID tenantId,
            @PathVariable UUID id
    ) {
        return service.getById(resolveTenant(req, tenantId), id);
    }

    @PostMapping
    public ResponseEntity<DefinitionResponse> register(
            HttpServletRequest req,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID tenantId,
            @RequestBody WorkflowDefinition definition
    ) {
        StoredDefinition saved = service.register(resolveTenant(req, tenantId), definition);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new DefinitionResponse(saved.id(), saved.name(), saved.version(), saved.createdAt()));
    }

    public static UUID resolveTenant(HttpServletRequest req, UUID headerTenantId) {
        AuthPrincipal p = (AuthPrincipal) req.getAttribute(SecurityFilter.ATTR_PRINCIPAL);
        if (p != null) {
            return p.tenantId();
        }
        return headerTenantId != null ? headerTenantId : DEFAULT_TENANT_ID;
    }

    public record DefinitionResponse(UUID id, String name, int version, Instant createdAt) {
    }
}
