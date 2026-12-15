package io.chronos.worker;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class ChronosWorkerClient {

    private static final TypeReference<List<TaskContext>> TASK_LIST_TYPE = new TypeReference<>() {};

    private final String baseUrl;
    private final HttpClient http;
    private final ObjectMapper mapper;

    public ChronosWorkerClient(String baseUrl) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        this.mapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    }

    public List<TaskContext> claim(String workerId, List<String> types, int maxTasks)
            throws IOException, InterruptedException {
        String body = mapper.writeValueAsString(Map.of(
                "workerId", workerId,
                "types", types,
                "maxTasks", maxTasks
        ));
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/internal/v1/tasks/claim"))
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(10))
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() >= 200 && res.statusCode() < 300) {
            return mapper.readValue(res.body(), TASK_LIST_TYPE);
        }
        throw new IllegalStateException("Claim failed with status " + res.statusCode() + ": " + res.body());
    }

    public boolean heartbeat(UUID stepId, long fence) throws IOException, InterruptedException {
        String body = mapper.writeValueAsString(Map.of("fence", fence));
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/internal/v1/tasks/" + stepId + "/heartbeat"))
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(5))
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() == 409) {
            return false;
        }
        if (res.statusCode() >= 200 && res.statusCode() < 300) {
            return true;
        }
        throw new IllegalStateException("Heartbeat failed with status " + res.statusCode());
    }

    public void complete(UUID stepId, long fence, Map<String, Object> result)
            throws IOException, InterruptedException {
        String body = mapper.writeValueAsString(Map.of(
                "fence", fence,
                "result", result == null ? Map.of() : result
        ));
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/internal/v1/tasks/" + stepId + "/complete"))
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(10))
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() == 409) {
            return; // Stale fence rejected by server
        }
        if (res.statusCode() < 200 || res.statusCode() >= 300) {
            throw new IllegalStateException("Complete failed with status " + res.statusCode() + ": " + res.body());
        }
    }

    public void fail(UUID stepId, long fence, String errorCode, boolean retryable)
            throws IOException, InterruptedException {
        String body = mapper.writeValueAsString(Map.of(
                "fence", fence,
                "errorCode", errorCode == null ? "ACTIVITY_ERROR" : errorCode,
                "retryable", retryable
        ));
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/internal/v1/tasks/" + stepId + "/fail"))
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(10))
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() == 409) {
            return;
        }
        if (res.statusCode() < 200 || res.statusCode() >= 300) {
            throw new IllegalStateException("Fail report failed with status " + res.statusCode() + ": " + res.body());
        }
    }
}
