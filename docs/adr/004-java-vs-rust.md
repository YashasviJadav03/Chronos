# ADR 004: Java 21 + Spring Boot vs Rust

## Status
Accepted

## Context
Chronos targets rapid, reliable backend delivery with mature JDBC/Flyway/Testcontainers/gRPC/OpenTelemetry ecosystems.

## Decision
Use Java 21 with Spring Boot 3.4, Spring JDBC, Flyway, JUnit 5, and Testcontainers, keeping `engine-core` pure Java with zero Spring or database dependencies.

## Consequences
- High developer velocity, strong virtual-thread/concurrency support, and first-class Testcontainers PostgreSQL integration.
- Pure `engine-core` module remains fast to unit-test and decoupled from framework lock-in.
