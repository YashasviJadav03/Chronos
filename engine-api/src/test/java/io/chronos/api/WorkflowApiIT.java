package io.chronos.api;

import io.chronos.api.controller.WorkflowDefinitionController.DefinitionResponse;
import io.chronos.api.controller.WorkflowRunController.StartRunRequest;
import io.chronos.api.controller.WorkflowRunController.StartRunResponse;
import io.chronos.core.model.RunStatus;
import io.chronos.core.model.WorkflowDefinition;
import io.chronos.core.model.WorkflowNode;
import io.chronos.store.model.RunDetail;
import io.chronos.store.model.RunPage;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

@Testcontainers
@SpringBootTest(classes = ChronosApiApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class WorkflowApiIT {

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

    @Test
    void registerDefinitionStartRunAndInspectDetailAndEvents() {
        WorkflowDefinition def = new WorkflowDefinition("order", 1, List.of(
                new WorkflowNode("reserve", "inventory.reserve", List.of(), "inventory.release", null, null, 30, 0, null, Map.of()),
                new WorkflowNode("charge", "payment.charge", List.of("reserve"), "payment.refund", null, null, 30, 0, null, Map.of())
        ));

        ResponseEntity<DefinitionResponse> defRes = rest.postForEntity("/api/v1/definitions", def, DefinitionResponse.class);
        assertEquals(HttpStatus.CREATED, defRes.getStatusCode());
        assertNotNull(defRes.getBody());
        assertEquals("order", defRes.getBody().name());

        // Reject cyclic definition with 400
        WorkflowDefinition cyclic = new WorkflowDefinition("bad", 1, List.of(
                new WorkflowNode("a", "inventory.reserve", List.of("b"), null, null, null, null, 0, null, Map.of()),
                new WorkflowNode("b", "payment.charge", List.of("a"), null, null, null, null, 0, null, Map.of())
        ));
        assertEquals(HttpStatus.BAD_REQUEST, rest.postForEntity("/api/v1/definitions", cyclic, Map.class).getStatusCode());

        // Start run with Idempotency-Key -> 202
        HttpHeaders headers = new HttpHeaders();
        headers.set("Idempotency-Key", "api-key-1");
        HttpEntity<StartRunRequest> startReq = new HttpEntity<>(
                new StartRunRequest("order", 1, Map.of("orderId", "ord-1")), headers);

        ResponseEntity<StartRunResponse> startRes = rest.postForEntity("/api/v1/runs", startReq, StartRunResponse.class);
        assertEquals(HttpStatus.ACCEPTED, startRes.getStatusCode());
        assertNotNull(startRes.getBody());
        UUID runId = startRes.getBody().runId();
        assertEquals(RunStatus.RUNNING, startRes.getBody().status());

        // Conflicting payload with same key -> 409
        HttpEntity<StartRunRequest> conflictReq = new HttpEntity<>(
                new StartRunRequest("order", 1, Map.of("orderId", "ord-DIFFERENT")), headers);
        assertEquals(HttpStatus.CONFLICT, rest.postForEntity("/api/v1/runs", conflictReq, Map.class).getStatusCode());

        // Get run detail -> 200
        ResponseEntity<RunDetail> detailRes = rest.getForEntity("/api/v1/runs/" + runId, RunDetail.class);
        assertEquals(HttpStatus.OK, detailRes.getStatusCode());
        assertNotNull(detailRes.getBody());
        assertEquals(2, detailRes.getBody().steps().size());

        // List runs -> 200
        ResponseEntity<RunPage> pageRes = rest.getForEntity("/api/v1/runs?limit=10", RunPage.class);
        assertEquals(HttpStatus.OK, pageRes.getStatusCode());
        assertNotNull(pageRes.getBody());
        assertEquals(1, pageRes.getBody().items().size());

        // Events -> 200
        ResponseEntity<List> eventsRes = rest.getForEntity("/api/v1/runs/" + runId + "/events?afterSeq=0", List.class);
        assertEquals(HttpStatus.OK, eventsRes.getStatusCode());
        assertNotNull(eventsRes.getBody());
        assertEquals(3, eventsRes.getBody().size());

        // Cross-tenant isolation -> 404
        HttpHeaders otherTenant = new HttpHeaders();
        otherTenant.set("X-Tenant-Id", UUID.randomUUID().toString());
        ResponseEntity<Map> forbiddenRes = rest.exchange(
                "/api/v1/runs/" + runId, HttpMethod.GET, new HttpEntity<>(otherTenant), Map.class);
        assertEquals(HttpStatus.NOT_FOUND, forbiddenRes.getStatusCode());
    }
}
