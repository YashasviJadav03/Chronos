package io.chronos.api;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication(scanBasePackages = "io.chronos")
public class ChronosApiApplication {
    public static void main(String[] args) {
        SpringApplication.run(ChronosApiApplication.class, args);
    }
}
