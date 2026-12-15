package io.chronos.store.outbox;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Polls pending outbox records and publishes them without blocking authoritative workflow progress.
 */
@Service
public class OutboxRelayService {

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectProvider<OutboxPublisher> publisherProvider;
    private final Clock clock;

    public OutboxRelayService(
            NamedParameterJdbcTemplate jdbc,
            ObjectProvider<OutboxPublisher> publisherProvider,
            Clock clock
    ) {
        this.jdbc = jdbc;
        this.publisherProvider = publisherProvider;
        this.clock = clock;
    }

    @Transactional
    public int relayBatch(int limit) {
        OutboxPublisher publisher = publisherProvider.getIfAvailable();
        if (publisher == null) {
            return 0;
        }
        Instant now = clock.instant();
        OffsetDateTime utcNow = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);

        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT id, run_id, event_seq, topic, payload_json::text AS payload_json, retry_count
                FROM outbox
                WHERE published_at IS NULL
                  AND (lease_until IS NULL OR lease_until <= :now)
                ORDER BY created_at ASC
                LIMIT :limit
                FOR UPDATE SKIP LOCKED
                """, new MapSqlParameterSource("now", utcNow).addValue("limit", Math.max(1, limit)));

        int published = 0;
        for (Map<String, Object> row : rows) {
            UUID id = (UUID) row.get("id");
            UUID runId = (UUID) row.get("run_id");
            long seq = ((Number) row.get("event_seq")).longValue();
            String topic = (String) row.get("topic");
            String payload = (String) row.get("payload_json");
            String key = runId + ":" + seq;

            try {
                publisher.publish(topic, key, payload);
                jdbc.update("UPDATE outbox SET published_at = :now, lease_until = NULL WHERE id = :id",
                        new MapSqlParameterSource("now", utcNow).addValue("id", id));
                published++;
            } catch (Exception ex) {
                int retries = ((Number) row.get("retry_count")).intValue() + 1;
                OffsetDateTime backoffUntil = OffsetDateTime.ofInstant(now.plusSeconds(Math.min(60, 1L << Math.min(retries, 5))), ZoneOffset.UTC);
                jdbc.update("""
                        UPDATE outbox
                        SET retry_count = :retries,
                            last_error = :err,
                            lease_until = :until
                        WHERE id = :id
                        """, new MapSqlParameterSource()
                        .addValue("retries", retries)
                        .addValue("err", ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage())
                        .addValue("until", backoffUntil)
                        .addValue("id", id));
            }
        }
        return published;
    }

    /**
     * Duplicate-tolerant event consumer helper backed by kafka_dedupe primary key.
     *
     * @return true if this event was newly processed, false if it was a duplicate.
     */
    @Transactional
    public boolean consumeIdempotently(String eventKey) {
        int inserted = jdbc.update("""
                INSERT INTO kafka_dedupe (event_key, processed_at)
                VALUES (:key, :now)
                ON CONFLICT (event_key) DO NOTHING
                """, new MapSqlParameterSource()
                .addValue("key", eventKey)
                .addValue("now", OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC)));
        return inserted == 1;
    }
}
