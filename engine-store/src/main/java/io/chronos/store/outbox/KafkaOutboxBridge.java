package io.chronos.store.outbox;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

@Configuration
@ConditionalOnProperty(name = "chronos.kafka.enabled", havingValue = "true")
public class KafkaOutboxBridge {

    private final OutboxRelayService relayService;
    private final AtomicInteger uniqueProcessedCount = new AtomicInteger(0);

    public KafkaOutboxBridge(OutboxRelayService relayService) {
        this.relayService = relayService;
    }

    @Bean
    public OutboxPublisher kafkaOutboxPublisher(KafkaTemplate<String, String> kafkaTemplate) {
        return (topic, key, payloadJson) ->
                kafkaTemplate.send(topic, key, payloadJson).get(3, TimeUnit.SECONDS);
    }

    @KafkaListener(topics = "chronos.workflow.events", groupId = "${spring.kafka.consumer.group-id:chronos-notifications}")
    public void onWorkflowEvent(ConsumerRecord<String, String> record) {
        String eventKey = record.key() != null ? record.key() : String.valueOf(record.offset());
        if (relayService.consumeIdempotently(eventKey)) {
            uniqueProcessedCount.incrementAndGet();
        }
    }

    public int getUniqueProcessedCount() {
        return uniqueProcessedCount.get();
    }
}
