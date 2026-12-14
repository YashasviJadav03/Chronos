package io.chronos.api.controller;

import io.chronos.store.model.WorkerInfo;
import io.chronos.store.service.TaskExecutionService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/workers")
public class WorkerController {

    private final TaskExecutionService taskService;

    public WorkerController(TaskExecutionService taskService) {
        this.taskService = taskService;
    }

    @GetMapping
    public List<WorkerInfo> listWorkers() {
        return taskService.listWorkers();
    }
}
