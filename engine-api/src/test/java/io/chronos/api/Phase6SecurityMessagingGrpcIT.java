package io.chronos.api;

import io.chronos.api.controller.WorkflowRunController.StartRunRequest;
import io.chronos.api.controller.WorkflowRunController.StartRunResponse;
import io.chronos.api.grpc.GrpcWorkerServer;
import io.chronos.api.security.AuthService;
import io.chronos.core.model.RunStatus;
import io.chronos.core.model.WorkflowDefinition;
import io.chronos.core.model.WorkflowNode;
import io.chronos.proto.worker.v1.ClaimTasksRequest;
import io.chronos.proto.worker.v1.CompleteTaskRequest;
import io.chronos.proto.worker.v1.HeartbeatRequest;
import io.chronos.proto.worker.v1.WorkerTransportServiceGrpc;
import io.chronos.store.model.RunDetail;
import io.chronos.store.outbox.OutboxRelayService;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Testcontainers
@SpringBootTest(
        classes = ChronosApiApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "chronos.auth.enabled=true",
                "chronos.grpc.enabled=true",
                "chronos.grpc.port=0"
        }
)
class Phase6SecurityMessagingGrpcIT {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16.6-alpine")
            .withDatabaseName("chronos")
            .withUsername("chronos")
            .withPassword("chronos_test");

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired
    TestRestTemplate rest;

    @Autowired
    AuthService authService;

    @Autowired
    GrpcWorkerServer grpcServer;

    @Autowired
    OutboxRelayService outboxRelay;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void authRolesExpiredCredentialsAndTenantIsolationEnforced() {
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();
        authService.ensureTenant(tenantA, "tenant-a");
        authService.ensureTenant(tenantB, "tenant-b");

        String opJwtA = authService.issueJwt("alice", tenantA, "OPERATOR", 300);
        String viewerJwtA = authService.issueJwt("bob", tenantA, "VIEWER", 300);
        String expiredJwtA = authService.issueJwt("alice", tenantA, "OPERATOR", -60);
        String opJwtB = authService.issueJwt("charlie", tenantB, "OPERATOR", 300);

        String validKeyA = authService.createApiKey(tenantA, "OPERATOR", Instant.now().plusSeconds(300));
        String expiredKeyA = authService.createApiKey(tenantA, "OPERATOR", Instant.now().minusSeconds(60));

        // 1. Unauthenticated -> 401
        assertEquals(HttpStatus.UNAUTHORIZED, rest.getForEntity("/api/v1/runs", Map.class).getStatusCode());

        // 2. Expired JWT & expired API key -> 401
        HttpHeaders expJwtHeaders = new HttpHeaders();
        expJwtHeaders.setBearerAuth(expiredJwtA);
        assertEquals(HttpStatus.UNAUTHORIZED,
                rest.exchange("/api/v1/runs", HttpMethod.GET, new HttpEntity<>(expJwtHeaders), Map.class).getStatusCode());

        HttpHeaders expKeyHeaders = new HttpHeaders();
        expKeyHeaders.set("X-API-Key", expiredKeyA);
        assertEquals(HttpStatus.UNAUTHORIZED,
                rest.exchange("/api/v1/runs", HttpMethod.GET, new HttpEntity<>(expKeyHeaders), Map.class).getStatusCode());

        // 3. VIEWER cannot POST definitions -> 403
        WorkflowDefinition def = new WorkflowDefinition("sec-order", 1, List.of(
                new WorkflowNode("reserve", "inventory.reserve", List.of(), null, null, null, 30, 0, null, Map.of())
        ));
        HttpHeaders viewerHeaders = new HttpHeaders();
        viewerHeaders.setBearerAuth(viewerJwtA);
        assertEquals(HttpStatus.FORBIDDEN,
                rest.postForEntity("/api/v1/definitions", new HttpEntity<>(def, viewerHeaders), Map.class).getStatusCode());

        // 4. OPERATOR in Tenant A registers definition and starts run via API key
        HttpHeaders opHeadersA = new HttpHeaders();
        opHeadersA.setBearerAuth(opJwtA);
        assertEquals(HttpStatus.CREATED,
                rest.postForEntity("/api/v1/definitions", new HttpEntity<>(def, opHeadersA), Map.class).getStatusCode());

        HttpHeaders keyHeadersA = new HttpHeaders();
        keyHeadersA.set("X-API-Key", validKeyA);
        keyHeadersA.set("Idempotency-Key", "sec-run-1");
        ResponseEntity<StartRunResponse> startRes = rest.postForEntity(
                "/api/v1/runs",
                new HttpEntity<>(new StartRunRequest("sec-order", 1, Map.of()), keyHeadersA),
                StartRunResponse.class);
        assertEquals(HttpStatus.ACCEPTED, startRes.getStatusCode());
        UUID runId = startRes.getBody().runId();

        // 5. Tenant B cannot read Tenant A's run even if spoofing X-Tenant-Id -> 404
        HttpHeaders opHeadersB = new HttpHeaders();
        opHeadersB.setBearerAuth(opJwtB);
        opHeadersB.set("X-Tenant-Id", tenantA.toString());
        assertEquals(HttpStatus.NOT_FOUND,
                rest.exchange("/api/v1/runs/" + runId, HttpMethod.GET, new HttpEntity<>(opHeadersB), Map.class).getStatusCode());
    }

    @Test
    void grpcWorkerTransportParityAndOutboxDedupe() {
        UUID tenantId = UUID.randomUUID();
        authService.ensureTenant(tenantId, "tenant-grpc");
        String jwt = authService.issueJwt("grpc-op", tenantId, "OPERATOR", 300);

        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(jwt);
        WorkflowDefinition def = new WorkflowDefinition("grpc-flow", 1, List.of(
                new WorkflowNode("step1", "email.send", List.of(), null, null, null, 30, 0, null, Map.of("item", "/item"))
        ));
        assertEquals(HttpStatus.CREATED,
                rest.postForEntity("/api/v1/definitions", new HttpEntity<>(def, headers), Map.class).getStatusCode());

        headers.set("Idempotency-Key", "grpc-run-1");
        UUID runId = rest.postForEntity("/api/v1/runs",
                new HttpEntity<>(new StartRunRequest("grpc-flow", 1, Map.of("item", "book")), headers),
                StartRunResponse.class).getBody().runId();

        // Authoritative workflow progressed and outbox rows created even without Kafka broker
        Integer outboxCount = jdbc.queryForObject(
                "SELECT count(*) FROM outbox WHERE run_id = ?", Integer.class, runId);
        assertTrue(outboxCount >= 3);

        // Duplicate-tolerant consumer dedupe check
        String eventKey = runId + ":1";
        assertTrue(outboxRelay.consumeIdempotently(eventKey));
        assertFalse(outboxRelay.consumeIdempotently(eventKey));

        // gRPC client claims, heartbeats, rejects stale fence, and completes
        ManagedChannel channel = ManagedChannelBuilder.forAddress("localhost", grpcServer.getPort())
                .usePlaintext()
                .build();
        try {
            var stub = WorkerTransportServiceGrpc.newBlockingStub(channel);
            var claimRes = stub.claimTasks(ClaimTasksRequest.newBuilder()
                    .setWorkerId("grpc-worker-1")
                    .addTypes("email.send")
                    .setMaxTasks(1)
                    .build());
            assertEquals(1, claimRes.getTasksCount());
            var task = claimRes.getTasks(0);

            assertTrue(stub.heartbeat(HeartbeatRequest.newBuilder()
                    .setStepId(task.getStepId())
                    .setFence(task.getFence())
                    .build()).getOk());

            StatusRuntimeException staleEx = assertThrows(StatusRuntimeException.class, () ->
                    stub.heartbeat(HeartbeatRequest.newBuilder()
                            .setStepId(task.getStepId())
                            .setFence(task.getFence() + 99)
                            .build()));
            assertEquals(Status.Code.FAILED_PRECONDITION, staleEx.getStatus().getCode());

            var completeRes = stub.completeTask(CompleteTaskRequest.newBuilder()
                    .setStepId(task.getStepId())
                    .setFence(task.getFence())
                    .setResultJson("{\"grpc\":true}")
                    .build());
            assertNotNull(completeRes.getResultJson());
        } finally {
            channel.shutdownNow();
        }

        RunDetail detail = rest.exchange("/api/v1/runs/" + runId, HttpMethod.GET, new HttpEntity<>(headers), RunDetail.class).getBody();
        assertNotNull(detail);
        assertEquals(RunStatus.SUCCEEDED, detail.run().status());
    }
}
