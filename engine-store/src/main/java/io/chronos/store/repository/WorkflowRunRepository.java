package io.chronos.store.repository;

import io.chronos.core.model.RunStatus;
import io.chronos.store.model.RunPage;
import io.chronos.store.model.StoredRun;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Repository
public class WorkflowRunRepository {

    private final NamedParameterJdbcTemplate jdbc;
    private final JsonSupport json;
    private final RowMapper<StoredRun> rowMapper;

    public WorkflowRunRepository(NamedParameterJdbcTemplate jdbc, JsonSupport json) {
        this.jdbc = jdbc;
        this.json = json;
        this.rowMapper = (rs, rowNum) -> {
            String outputStr = rs.getString("output_json");
            return new StoredRun(
                    rs.getObject("id", UUID.class),
                    rs.getObject("tenant_id", UUID.class),
                    rs.getObject("definition_id", UUID.class),
                    RunStatus.valueOf(rs.getString("status")),
                    rs.getString("start_key"),
                    rs.getString("request_hash"),
                    this.json.toMap(rs.getString("input_json")),
                    outputStr == null ? null : this.json.toMap(outputStr),
                    rs.getLong("next_event_seq"),
                    rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                    rs.getObject("updated_at", OffsetDateTime.class).toInstant(),
                    rs.getLong("version")
            );
        };
    }

    /**
     * Attempts to insert a new run; returns true if inserted, false if (tenant_id, start_key) already exists.
     */
    public boolean insertIfAbsent(
            UUID id,
            UUID tenantId,
            UUID definitionId,
            RunStatus status,
            String startKey,
            String requestHash,
            Map<String, Object> input,
            long nextEventSeq,
            Instant now
    ) {
        String sql = """
                INSERT INTO workflow_run (
                    id, tenant_id, definition_id, status, start_key, request_hash,
                    input_json, next_event_seq, created_at, updated_at, version
                )
                VALUES (
                    :id, :tenantId, :definitionId, :status, :startKey, :requestHash,
                    CAST(:inputJson AS jsonb), :nextEventSeq, :now, :now, 0
                )
                ON CONFLICT (tenant_id, start_key) DO NOTHING
                """;
        OffsetDateTime utcNow = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
        int rows = jdbc.update(sql, new MapSqlParameterSource()
                .addValue("id", id)
                .addValue("tenantId", tenantId)
                .addValue("definitionId", definitionId)
                .addValue("status", status.name())
                .addValue("startKey", startKey)
                .addValue("requestHash", requestHash)
                .addValue("inputJson", json.toJson(input == null ? Map.of() : input))
                .addValue("nextEventSeq", nextEventSeq)
                .addValue("now", utcNow));
        return rows == 1;
    }

    public Optional<StoredRun> findById(UUID tenantId, UUID id) {
        String sql = """
                SELECT id, tenant_id, definition_id, status, start_key, request_hash,
                       input_json::text AS input_json, output_json::text AS output_json,
                       next_event_seq, created_at, updated_at, version
                FROM workflow_run
                WHERE tenant_id = :tenantId AND id = :id
                """;
        return jdbc.query(sql, new MapSqlParameterSource("tenantId", tenantId).addValue("id", id), rowMapper)
                .stream().findFirst();
    }

    public Optional<StoredRun> findByStartKey(UUID tenantId, String startKey) {
        String sql = """
                SELECT id, tenant_id, definition_id, status, start_key, request_hash,
                       input_json::text AS input_json, output_json::text AS output_json,
                       next_event_seq, created_at, updated_at, version
                FROM workflow_run
                WHERE tenant_id = :tenantId AND start_key = :startKey
                """;
        return jdbc.query(sql,
                new MapSqlParameterSource("tenantId", tenantId).addValue("startKey", startKey),
                rowMapper).stream().findFirst();
    }

    public RunPage listRuns(UUID tenantId, RunStatus status, String cursor, int limit) {
        int clampedLimit = Math.max(1, Math.min(limit, 100));
        StringBuilder sql = new StringBuilder("""
                SELECT id, tenant_id, definition_id, status, start_key, request_hash,
                       input_json::text AS input_json, output_json::text AS output_json,
                       next_event_seq, created_at, updated_at, version
                FROM workflow_run
                WHERE tenant_id = :tenantId
                """);
        MapSqlParameterSource params = new MapSqlParameterSource("tenantId", tenantId)
                .addValue("limitPlusOne", clampedLimit + 1);

        if (status != null) {
            sql.append(" AND status = :status");
            params.addValue("status", status.name());
        }
        if (cursor != null && !cursor.isBlank()) {
            CursorToken decoded = decodeCursor(cursor);
            sql.append(" AND (created_at, id) < (:cursorTime, :cursorId)");
            params.addValue("cursorTime", OffsetDateTime.ofInstant(decoded.createdAt(), ZoneOffset.UTC));
            params.addValue("cursorId", decoded.id());
        }
        sql.append(" ORDER BY created_at DESC, id DESC LIMIT :limitPlusOne");

        List<StoredRun> rows = jdbc.query(sql.toString(), params, rowMapper);
        String nextCursor = null;
        if (rows.size() > clampedLimit) {
            rows = rows.subList(0, clampedLimit);
            StoredRun last = rows.get(rows.size() - 1);
            nextCursor = encodeCursor(last.createdAt(), last.id());
        }
        return new RunPage(List.copyOf(rows), nextCursor);
    }

    private static String encodeCursor(Instant createdAt, UUID id) {
        String raw = createdAt.toString() + "|" + id;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    private static CursorToken decodeCursor(String cursor) {
        try {
            String raw = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            int idx = raw.indexOf('|');
            if (idx <= 0) {
                throw new IllegalArgumentException("Invalid cursor format");
            }
            return new CursorToken(Instant.parse(raw.substring(0, idx)), UUID.fromString(raw.substring(idx + 1)));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Invalid cursor token", e);
        }
    }

    private record CursorToken(Instant createdAt, UUID id) {
    }
}
