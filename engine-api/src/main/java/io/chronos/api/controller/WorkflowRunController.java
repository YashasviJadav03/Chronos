package io.chronos.api.controller;

import io.chronos.core.event.WorkflowEvent;
import io.chronos.core.model.RunStatus;
import io.chronos.store.model.RunDetail;
import io.chronos.store.model.RunPage;
import io.chronos.store.model.StoredRun;
import io.chronos.store.service.WorkflowRunService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/runs")
public class WorkflowRunController {

    private final WorkflowRunService service;

    public WorkflowRunController(WorkflowRunService service) {
        this.service = service;
    }

    @PostMapping
    public ResponseEntity<StartRunResponse> startRun(
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID tenantId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody StartRunRequest request
    ) {
        UUID effectiveTenant = tenantId != null ? tenantId : WorkflowDefinitionController.DEFAULT_TENANT_ID;
        StoredRun run = service.startRun(
                effectiveTenant,
                request.definitionName(),
                request.definitionVersion(),
                idempotencyKey,
                request.input()
        );
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(new StartRunResponse(run.id(), run.status(), run.createdAt()));
    }

    @GetMapping
    public RunPage listRuns(
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID tenantId,
            @RequestParam(required = false) RunStatus status,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit
    ) {
        UUID effectiveTenant = tenantId != null ? tenantId : WorkflowDefinitionController.DEFAULT_TENANT_ID;
        return service.listRuns(effectiveTenant, status, cursor, limit);
    }

    @GetMapping("/{id}")
    public RunDetail getRun(
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID tenantId,
            @PathVariable UUID id
    ) {
        UUID effectiveTenant = tenantId != null ? tenantId : WorkflowDefinitionController.DEFAULT_TENANT_ID;
        return service.getRun(effectiveTenant, id);
    }

    @GetMapping("/{id}/events")
    public List<WorkflowEvent> getEvents(
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID tenantId,
            @PathVariable UUID id,
            @RequestParam(defaultValue = "0") long afterSeq
    ) {
        UUID effectiveTenant = tenantId != null ? tenantId : WorkflowDefinitionController.DEFAULT_TENANT_ID;
        return service.getEvents(effectiveTenant, id, afterSeq);
    }

    public record StartRunRequest(
            @NotBlank String definitionName,
            @Min(1) int definitionVersion,
            Map<String, Object> input
    ) {
    }

    public record StartRunResponse(UUID runId, RunStatus status, Instant createdAt) {
    }
}
