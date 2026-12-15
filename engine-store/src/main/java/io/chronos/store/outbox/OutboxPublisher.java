package io.chronos.store.outbox;

@FunctionalInterface
public interface OutboxPublisher {
    void publish(String topic, String key, String payloadJson) throws Exception;
}
