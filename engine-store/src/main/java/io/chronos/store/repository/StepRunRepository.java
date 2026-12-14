package io.chronos.store.repository;

import io.chronos.core.model.StepStatus;
import io.chronos.store.model.StoredStep;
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
public class StepRunRepository {

    private final NamedParameterJdbcTemplate jdbc;
    private final JsonSupport json;
    private final RowMapper<StoredStep> rowMapper;

    public StepRunRepository(NamedParameterJdbcTemplate jdbc, JsonSupport json) {
        this.jdbc = jdbc;
        this.json = json;
        this.rowMapper = (rs, rowNum) -> {
            OffsetDateTime availableAt = rs.getObject("available_at", OffsetDateTime.class);
            OffsetDateTime leaseUntil = rs.getObject("lease_until", OffsetDateTime.class);
            String resultStr = rs.getString("result_json");
            Integer compOrder = rs.getObject("compensation_order", Integer.class);
            return new StoredStep(
                    rs.getObject("id", UUID.class),
                    rs.getObject("run_id", UUID.class),
                    rs.getString("node_id"),
                    rs.getString("node_type"),
                    rs.getString("compensate_type"),
                    compOrder,
                    StepStatus.valueOf(rs.getString("status")),
                    rs.getInt("attempt"),
                    rs.getInt("max_attempts"),
                    rs.getInt("priority"),
                    availableAt == null ? null : availableAt.toInstant(),
                    leaseUntil == null ? null : leaseUntil.toInstant(),
                    rs.getString("lease_owner"),
                    rs.getLong("fencing_token"),
                    resultStr == null ? null : this.json.toMap(resultStr),
                    rs.getString("error_code"),
                    rs.getString("effect_key"),
                    rs.getString("compensation_effect_key")
            );
        };
    }

    public void insertAll(List<StoredStep> steps) {
        String sql = """
                INSERT INTO step_run (
                    id, run_id, node_id, node_type, compensate_type, compensation_order,
                    status, attempt, max_attempts, priority,
                    available_at, lease_until, lease_owner, fencing_token,
                    result_json, error_code, effect_key, compensation_effect_key
                )
                VALUES (
                    :id, :runId, :nodeId, :nodeType, :compensateType, :compensationOrder,
                    :status, :attempt, :maxAttempts, :priority,
                    :availableAt, :leaseUntil, :leaseOwner, :fencingToken,
                    CAST(:resultJson AS jsonb), :errorCode, :effectKey, :compensationEffectKey
                )
                """;
        SqlParameterSource[] batch = steps.stream().map(s -> new MapSqlParameterSource()
                .addValue("id", s.id())
                .addValue("runId", s.runId())
                .addValue("nodeId", s.nodeId())
                .addValue("nodeType", s.nodeType())
                .addValue("compensateType", s.compensateType())
                .addValue("compensationOrder", s.compensationOrder())
                .addValue("status", s.status().name())
                .addValue("attempt", s.attempt())
                .addValue("maxAttempts", s.maxAttempts())
                .addValue("priority", s.priority())
                .addValue("availableAt", s.availableAt() == null ? null : OffsetDateTime.ofInstant(s.availableAt(), ZoneOffset.UTC))
                .addValue("leaseUntil", s.leaseUntil() == null ? null : OffsetDateTime.ofInstant(s.leaseUntil(), ZoneOffset.UTC))
                .addValue("leaseOwner", s.leaseOwner())
                .addValue("fencingToken", s.fencingToken())
                .addValue("resultJson", s.result() == null ? null : json.toJson(s.result()))
                .addValue("errorCode", s.errorCode())
                .addValue("effectKey", s.effectKey())
                .addValue("compensationEffectKey", s.compensationEffectKey())
        ).toArray(SqlParameterSource[]::new);

        jdbc.batchUpdate(sql, batch);
    }

    public List<StoredStep> findByRunId(UUID runId) {
        String sql = """
                SELECT id, run_id, node_id, node_type, compensate_type, compensation_order,
                       status, attempt, max_attempts, priority,
                       available_at, lease_until, lease_owner, fencing_token,
                       result_json::text AS result_json, error_code, effect_key, compensation_effect_key
                FROM step_run
                WHERE run_id = :runId
                ORDER BY node_id ASC
                """;
        return jdbc.query(sql, new MapSqlParameterSource("runId", runId), rowMapper);
    }
}
