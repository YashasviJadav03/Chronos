package io.chronos.scheduler;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication(scanBasePackages = "io.chronos")
public class ChronosSchedulerApplication {
    public static void main(String[] args) {
        SpringApplication.run(ChronosSchedulerApplication.class, args);
    }
}
