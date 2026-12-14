package io.chronos.store.repository;

import io.chronos.core.event.WorkflowEvent;
import io.chronos.core.event.WorkflowEventType;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

@Repository
public class WorkflowEventRepository {

    private final NamedParameterJdbcTemplate jdbc;
    private final JsonSupport json;
    private final RowMapper<WorkflowEvent> rowMapper;

    public WorkflowEventRepository(NamedParameterJdbcTemplate jdbc, JsonSupport json) {
        this.jdbc = jdbc;
        this.json = json;
        this.rowMapper = (rs, rowNum) -> new WorkflowEvent(
                rs.getObject("run_id", UUID.class),
                rs.getLong("seq"),
                WorkflowEventType.valueOf(rs.getString("type")),
                rs.getObject("occurred_at", OffsetDateTime.class).toInstant(),
                rs.getString("node_id"),
                this.json.toMap(rs.getString("payload_json"))
        );
    }

    public void appendAll(List<WorkflowEvent> events) {
        if (events.isEmpty()) {
            return;
        }
        String sql = """
                INSERT INTO workflow_event (run_id, seq, type, node_id, payload_json, occurred_at)
                VALUES (:runId, :seq, :type, :nodeId, CAST(:payloadJson AS jsonb), :occurredAt)
                """;
        SqlParameterSource[] batch = events.stream().map(e -> new MapSqlParameterSource()
                .addValue("runId", e.runId())
                .addValue("seq", e.seq())
                .addValue("type", e.type().name())
                .addValue("nodeId", e.nodeId())
                .addValue("payloadJson", json.toJson(e.payload()))
                .addValue("occurredAt", OffsetDateTime.ofInstant(e.occurredAt(), ZoneOffset.UTC))
        ).toArray(SqlParameterSource[]::new);

        jdbc.batchUpdate(sql, batch);

        String outboxSql = """
                INSERT INTO outbox (id, run_id, event_seq, topic, payload_json, created_at)
                VALUES (:id, :runId, :seq, 'chronos.workflow.events', CAST(:payloadJson AS jsonb), :createdAt)
                ON CONFLICT (run_id, event_seq, topic) DO NOTHING
                """;
        SqlParameterSource[] outboxBatch = events.stream().map(e -> new MapSqlParameterSource()
                .addValue("id", UUID.randomUUID())
                .addValue("runId", e.runId())
                .addValue("seq", e.seq())
                .addValue("payloadJson", json.toJson(e))
                .addValue("createdAt", OffsetDateTime.ofInstant(e.occurredAt(), ZoneOffset.UTC))
        ).toArray(SqlParameterSource[]::new);
        jdbc.batchUpdate(outboxSql, outboxBatch);
    }

    public List<WorkflowEvent> findByRunIdAfterSeq(UUID runId, long afterSeq) {
        String sql = """
                SELECT run_id, seq, type, node_id, payload_json::text AS payload_json, occurred_at
                FROM workflow_event
                WHERE run_id = :runId AND seq > :afterSeq
                ORDER BY seq ASC
                """;
        return jdbc.query(sql,
                new MapSqlParameterSource("runId", runId).addValue("afterSeq", afterSeq),
                rowMapper);
    }
}
