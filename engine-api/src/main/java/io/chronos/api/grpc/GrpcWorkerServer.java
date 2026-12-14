package io.chronos.api.grpc;

import io.chronos.proto.worker.v1.ClaimTasksRequest;
import io.chronos.proto.worker.v1.ClaimTasksResponse;
import io.chronos.proto.worker.v1.ClaimedTaskProto;
import io.chronos.proto.worker.v1.CompleteTaskRequest;
import io.chronos.proto.worker.v1.CompleteTaskResponse;
import io.chronos.proto.worker.v1.FailTaskRequest;
import io.chronos.proto.worker.v1.FailTaskResponse;
import io.chronos.proto.worker.v1.HeartbeatRequest;
import io.chronos.proto.worker.v1.HeartbeatResponse;
import io.chronos.proto.worker.v1.WorkerTransportServiceGrpc;
import io.chronos.store.exception.ConflictingStateException;
import io.chronos.store.exception.ResourceNotFoundException;
import io.chronos.store.model.ClaimedTask;
import io.chronos.store.repository.JsonSupport;
import io.chronos.store.service.TaskExecutionService;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
@ConditionalOnProperty(name = "chronos.grpc.enabled", havingValue = "true")
public class GrpcWorkerServer extends WorkerTransportServiceGrpc.WorkerTransportServiceImplBase {

    private final TaskExecutionService taskService;
    private final JsonSupport json;
    private final int port;
    private Server server;

    public GrpcWorkerServer(
            TaskExecutionService taskService,
            JsonSupport json,
            @Value("${chronos.grpc.port:9090}") int port
    ) {
        this.taskService = taskService;
        this.json = json;
        this.port = port;
    }

    @PostConstruct
    public void start() throws IOException {
        this.server = ServerBuilder.forPort(port).addService(this).build().start();
    }

    @PreDestroy
    public void stop() {
        if (server != null) {
            server.shutdownNow();
        }
    }

    public int getPort() {
        return server != null ? server.getPort() : port;
    }

    @Override
    public void claimTasks(ClaimTasksRequest request, StreamObserver<ClaimTasksResponse> responseObserver) {
        try {
            int max = request.getMaxTasks() > 0 ? request.getMaxTasks() : 1;
            List<ClaimedTask> claimed = taskService.claimTasks(request.getWorkerId(), request.getTypesList(), max);
            ClaimTasksResponse.Builder builder = ClaimTasksResponse.newBuilder();
            for (ClaimedTask t : claimed) {
                builder.addTasks(ClaimedTaskProto.newBuilder()
                        .setStepId(t.stepId().toString())
                        .setRunId(t.runId().toString())
                        .setNodeId(t.nodeId())
                        .setNodeType(t.nodeType())
                        .setInputJson(json.toJson(t.input()))
                        .setFence(t.fence())
                        .setLeaseUntil(t.leaseUntil().toString())
                        .setEffectKey(t.effectKey())
                        .build());
            }
            responseObserver.onNext(builder.build());
            responseObserver.onCompleted();
        } catch (Exception ex) {
            responseObserver.onError(mapException(ex));
        }
    }

    @Override
    public void heartbeat(HeartbeatRequest request, StreamObserver<HeartbeatResponse> responseObserver) {
        try {
            taskService.heartbeat(UUID.fromString(request.getStepId()), request.getFence());
            responseObserver.onNext(HeartbeatResponse.newBuilder().setOk(true).build());
            responseObserver.onCompleted();
        } catch (Exception ex) {
            responseObserver.onError(mapException(ex));
        }
    }

    @Override
    public void completeTask(CompleteTaskRequest request, StreamObserver<CompleteTaskResponse> responseObserver) {
        try {
            Map<String, Object> result = json.toMap(request.getResultJson());
            Map<String, Object> receipt = taskService.completeTask(
                    UUID.fromString(request.getStepId()), request.getFence(), result);
            responseObserver.onNext(CompleteTaskResponse.newBuilder().setResultJson(json.toJson(receipt)).build());
            responseObserver.onCompleted();
        } catch (Exception ex) {
            responseObserver.onError(mapException(ex));
        }
    }

    @Override
    public void failTask(FailTaskRequest request, StreamObserver<FailTaskResponse> responseObserver) {
        try {
            taskService.failTask(
                    UUID.fromString(request.getStepId()),
                    request.getFence(),
                    request.getErrorCode(),
                    request.getRetryable());
            responseObserver.onNext(FailTaskResponse.newBuilder().setOk(true).build());
            responseObserver.onCompleted();
        } catch (Exception ex) {
            responseObserver.onError(mapException(ex));
        }
    }

    private static Throwable mapException(Exception ex) {
        if (ex instanceof ConflictingStateException) {
            return Status.FAILED_PRECONDITION.withDescription(ex.getMessage()).asRuntimeException();
        }
        if (ex instanceof ResourceNotFoundException) {
            return Status.NOT_FOUND.withDescription(ex.getMessage()).asRuntimeException();
        }
        if (ex instanceof IllegalArgumentException) {
            return Status.INVALID_ARGUMENT.withDescription(ex.getMessage()).asRuntimeException();
        }
        return Status.INTERNAL.withDescription(ex.getMessage()).asRuntimeException();
    }
}
