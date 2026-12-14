package io.chronos.api.controller;

import io.chronos.store.service.WorkflowRunService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/overview")
public class OverviewController {

    private final WorkflowRunService runService;

    public OverviewController(WorkflowRunService runService) {
        this.runService = runService;
    }

    @GetMapping
    public Map<String, Object> overview(@RequestHeader(value = "X-Tenant-Id", required = false) UUID tenantId) {
        UUID effectiveTenant = tenantId != null ? tenantId : WorkflowDefinitionController.DEFAULT_TENANT_ID;
        return runService.getOverview(effectiveTenant);
    }
}
