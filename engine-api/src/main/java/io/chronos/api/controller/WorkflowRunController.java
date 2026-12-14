package io.chronos.api.controller;

import io.chronos.core.event.WorkflowEvent;
import io.chronos.core.model.RunStatus;
import io.chronos.store.model.RunDetail;
import io.chronos.store.model.RunPage;
import io.chronos.store.model.StoredRun;
import io.chronos.store.service.SagaAndSignalService;
import io.chronos.store.service.WorkflowRunService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

@RestController
@RequestMapping("/api/v1/runs")
public class WorkflowRunController {

    private final WorkflowRunService service;
    private final SagaAndSignalService sagaService;

    public WorkflowRunController(WorkflowRunService service, SagaAndSignalService sagaService) {
        this.service = service;
        this.sagaService = sagaService;
    }

    @PostMapping
    public ResponseEntity<StartRunResponse> startRun(
            HttpServletRequest httpReq,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID tenantId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody StartRunRequest request
    ) {
        UUID effectiveTenant = WorkflowDefinitionController.resolveTenant(httpReq, tenantId);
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
            HttpServletRequest httpReq,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID tenantId,
            @RequestParam(required = false) RunStatus status,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit
    ) {
        UUID effectiveTenant = WorkflowDefinitionController.resolveTenant(httpReq, tenantId);
        return service.listRuns(effectiveTenant, status, cursor, limit);
    }

    @GetMapping("/{id}")
    public RunDetail getRun(
            HttpServletRequest httpReq,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID tenantId,
            @PathVariable UUID id
    ) {
        UUID effectiveTenant = WorkflowDefinitionController.resolveTenant(httpReq, tenantId);
        return service.getRun(effectiveTenant, id);
    }

    @GetMapping("/{id}/events")
    public List<WorkflowEvent> getEvents(
            HttpServletRequest httpReq,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID tenantId,
            @PathVariable UUID id,
            @RequestParam(defaultValue = "0") long afterSeq
    ) {
        UUID effectiveTenant = WorkflowDefinitionController.resolveTenant(httpReq, tenantId);
        return service.getEvents(effectiveTenant, id, afterSeq);
    }

    @GetMapping("/{id}/attempts")
    public List<Map<String, Object>> getAttempts(
            HttpServletRequest httpReq,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID tenantId,
            @PathVariable UUID id
    ) {
        UUID effectiveTenant = WorkflowDefinitionController.resolveTenant(httpReq, tenantId);
        return service.getAttempts(effectiveTenant, id);
    }

    @GetMapping(value = "/{id}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamRunEvents(
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID tenantId,
            @RequestHeader(value = "Last-Event-ID", required = false) String lastEventId,
            @PathVariable UUID id,
            @RequestParam(defaultValue = "0") long afterSeq
    ) {
        UUID effectiveTenant = tenantId != null ? tenantId : WorkflowDefinitionController.DEFAULT_TENANT_ID;
        long initialSeq = afterSeq;
        if (lastEventId != null && !lastEventId.isBlank()) {
            try {
                initialSeq = Math.max(initialSeq, Long.parseLong(lastEventId.trim()));
            } catch (NumberFormatException ignored) {
            }
        }
        // Validate run exists before opening stream
        service.getRun(effectiveTenant, id);

        SseEmitter emitter = new SseEmitter(120_000L);
        ScheduledExecutorService poller = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "sse-run-" + id);
            t.setDaemon(true);
            return t;
        });
        long[] cursor = {initialSeq};
        emitter.onCompletion(poller::shutdownNow);
        emitter.onTimeout(() -> {
            poller.shutdownNow();
            emitter.complete();
        });
        emitter.onError(e -> poller.shutdownNow());

        poller.scheduleAtFixedRate(() -> {
            try {
                List<WorkflowEvent> events = service.getEvents(effectiveTenant, id, cursor[0]);
                for (WorkflowEvent ev : events) {
                    emitter.send(SseEmitter.event()
                            .id(String.valueOf(ev.seq()))
                            .name("workflow_event")
                            .data(ev));
                    cursor[0] = Math.max(cursor[0], ev.seq());
                }
                RunDetail detail = service.getRun(effectiveTenant, id);
                if (detail.run().status().isTerminal()) {
                    emitter.send(SseEmitter.event().name("run_terminal").data(Map.of("status", detail.run().status())));
                    emitter.complete();
                    poller.shutdownNow();
                }
            } catch (Exception ex) {
                emitter.completeWithError(ex);
                poller.shutdownNow();
            }
        }, 0, 400, TimeUnit.MILLISECONDS);

        return emitter;
    }

    @PostMapping("/{id}/signals")
    public ResponseEntity<Void> sendSignal(
            HttpServletRequest httpReq,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID tenantId,
            @PathVariable UUID id,
            @Valid @RequestBody SignalRequest req
    ) {
        UUID effectiveTenant = WorkflowDefinitionController.resolveTenant(httpReq, tenantId);
        sagaService.sendSignal(effectiveTenant, id, req.signalName(), req.dedupeKey(), req.payload());
        return ResponseEntity.accepted().build();
    }

    @PostMapping("/{id}/cancel")
    public ResponseEntity<Map<String, Object>> cancelRun(
            HttpServletRequest httpReq,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID tenantId,
            @PathVariable UUID id
    ) {
        UUID effectiveTenant = WorkflowDefinitionController.resolveTenant(httpReq, tenantId);
        RunStatus status = sagaService.cancelRun(effectiveTenant, id);
        return ResponseEntity.accepted().body(Map.of("runId", id, "status", status));
    }

    @PostMapping("/{id}/intervene")
    public ResponseEntity<Void> retryCompensation(
            HttpServletRequest httpReq,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID tenantId,
            @PathVariable UUID id,
            @Valid @RequestBody InterveneRequest req
    ) {
        UUID effectiveTenant = WorkflowDefinitionController.resolveTenant(httpReq, tenantId);
        sagaService.retryFailedCompensation(effectiveTenant, id, req.nodeId());
        return ResponseEntity.accepted().build();
    }

    public record SignalRequest(
            @NotBlank String signalName,
            String dedupeKey,
            Map<String, Object> payload
    ) {
    }

    public record InterveneRequest(@NotBlank String nodeId) {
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
