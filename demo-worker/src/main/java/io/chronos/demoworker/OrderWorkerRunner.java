package io.chronos.demoworker;

import io.chronos.worker.ActivityFailureException;
import io.chronos.worker.ChronosWorker;
import io.chronos.worker.ChronosWorkerClient;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Map;

@Component
public class OrderWorkerRunner {

    private final ChronosWorker worker;

    public OrderWorkerRunner(
            @Value("${chronos.api-url:http://localhost:8080}") String apiUrl,
            @Value("${chronos.worker.id:demo-worker-1}") String workerId
    ) {
        ChronosWorkerClient client = new ChronosWorkerClient(apiUrl);
        this.worker = new ChronosWorker(workerId, client, 4, 250L, 10_000L)
                .register("inventory.reserve", ctx -> Map.of("reserved", true, "effectKey", ctx.effectKey()))
                .register("inventory.release", ctx -> Map.of("released", true, "effectKey", ctx.effectKey()))
                .register("payment.charge", ctx -> Map.of("charged", true, "effectKey", ctx.effectKey()))
                .register("payment.refund", ctx -> Map.of("refunded", true, "effectKey", ctx.effectKey()))
                .register("shipping.create", ctx -> {
                    if (Boolean.TRUE.equals(ctx.input().get("failShipping"))) {
                        throw new ActivityFailureException("SHIPPING_FAILED", false, "Simulated shipping failure");
                    }
                    return Map.of("shipmentId", "ship-" + ctx.runId());
                })
                .register("email.send", ctx -> Map.of("sent", true));
    }

    @PostConstruct
    public void start() {
        worker.start();
    }

    @PreDestroy
    public void stop() {
        worker.shutdown(5_000L);
    }
}
