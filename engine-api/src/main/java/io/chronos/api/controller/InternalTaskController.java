package io.chronos.api.controller;

import io.chronos.store.model.ClaimedTask;
import io.chronos.store.service.TaskExecutionService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/internal/v1/tasks")
public class InternalTaskController {

    private final TaskExecutionService taskService;

    public InternalTaskController(TaskExecutionService taskService) {
        this.taskService = taskService;
    }

    @PostMapping("/claim")
    public List<ClaimedTask> claim(@Valid @RequestBody ClaimRequest req) {
        int max = req.maxTasks() != null ? req.maxTasks() : 1;
        return taskService.claimTasks(req.workerId(), req.types(), max);
    }

    @PostMapping("/{id}/heartbeat")
    public ResponseEntity<Void> heartbeat(@PathVariable UUID id, @Valid @RequestBody FenceRequest req) {
        taskService.heartbeat(id, req.fence());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/complete")
    public Map<String, Object> complete(@PathVariable UUID id, @Valid @RequestBody CompleteRequest req) {
        return taskService.completeTask(id, req.fence(), req.result());
    }

    @PostMapping("/{id}/fail")
    public ResponseEntity<Void> fail(@PathVariable UUID id, @Valid @RequestBody FailRequest req) {
        taskService.failTask(id, req.fence(), req.errorCode(), req.retryable());
        return ResponseEntity.ok().build();
    }

    public record ClaimRequest(
            @NotBlank String workerId,
            @NotEmpty List<String> types,
            @Min(1) Integer maxTasks
    ) {
    }

    public record FenceRequest(long fence) {
    }

    public record CompleteRequest(long fence, Map<String, Object> result) {
    }

    public record FailRequest(long fence, String errorCode, boolean retryable) {
    }
}
