package io.chronos.scheduler;

import io.chronos.store.service.TaskExecutionService;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
public class SchedulerLoop {

    private final TaskExecutionService taskService;

    public SchedulerLoop(TaskExecutionService taskService) {
        this.taskService = taskService;
    }

    @Scheduled(fixedDelayString = "${chronos.scheduler.tick-ms:1000}")
    public void tick() {
        taskService.sweepExpiredLeasesAndRetries();
    }
}
