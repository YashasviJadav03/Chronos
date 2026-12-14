package io.chronos.store.service;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration
public class ChronosEngineConfig {

    @Bean
    public Clock chronosClock() {
        return Clock.systemUTC();
    }
}
