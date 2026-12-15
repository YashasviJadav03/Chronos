package io.chronos.store.repository;

import io.chronos.core.model.WorkflowDefinition;
import io.chronos.store.exception.DuplicateDefinitionException;
import io.chronos.store.model.StoredDefinition;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

@Repository
public class WorkflowDefinitionRepository {

    private final NamedParameterJdbcTemplate jdbc;
    private final JsonSupport json;
    private final RowMapper<StoredDefinition> rowMapper;

    public WorkflowDefinitionRepository(NamedParameterJdbcTemplate jdbc, JsonSupport json) {
        this.jdbc = jdbc;
        this.json = json;
        this.rowMapper = (rs, rowNum) -> new StoredDefinition(
                rs.getObject("id", UUID.class),
                rs.getObject("tenant_id", UUID.class),
                rs.getString("name"),
                rs.getInt("version"),
                this.json.fromJson(rs.getString("graph_json"), WorkflowDefinition.class),
                rs.getObject("created_at", OffsetDateTime.class).toInstant()
        );
    }

    public StoredDefinition insert(UUID id, UUID tenantId, WorkflowDefinition definition, Instant createdAt) {
        String sql = """
                INSERT INTO workflow_definition (id, tenant_id, name, version, graph_json, created_at)
                VALUES (:id, :tenantId, :name, :version, CAST(:graphJson AS jsonb), :createdAt)
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("id", id)
                .addValue("tenantId", tenantId)
                .addValue("name", definition.name())
                .addValue("version", definition.version())
                .addValue("graphJson", json.toJson(definition))
                .addValue("createdAt", OffsetDateTime.ofInstant(createdAt, ZoneOffset.UTC));
        try {
            jdbc.update(sql, params);
        } catch (DuplicateKeyException e) {
            throw new DuplicateDefinitionException(
                    "Workflow definition already exists: " + definition.name() + " v" + definition.version());
        }
        return new StoredDefinition(id, tenantId, definition.name(), definition.version(), definition, createdAt);
    }

    public Optional<StoredDefinition> findById(UUID tenantId, UUID id) {
        String sql = """
                SELECT id, tenant_id, name, version, graph_json::text AS graph_json, created_at
                FROM workflow_definition
                WHERE tenant_id = :tenantId AND id = :id
                """;
        return jdbc.query(sql, new MapSqlParameterSource("tenantId", tenantId).addValue("id", id), rowMapper)
                .stream().findFirst();
    }

    public Optional<StoredDefinition> findByNameAndVersion(UUID tenantId, String name, int version) {
        String sql = """
                SELECT id, tenant_id, name, version, graph_json::text AS graph_json, created_at
                FROM workflow_definition
                WHERE tenant_id = :tenantId AND name = :name AND version = :version
                """;
        return jdbc.query(sql,
                new MapSqlParameterSource("tenantId", tenantId)
                        .addValue("name", name)
                        .addValue("version", version),
                rowMapper).stream().findFirst();
    }

    public java.util.List<StoredDefinition> listByTenant(UUID tenantId) {
        String sql = """
                SELECT id, tenant_id, name, version, graph_json::text AS graph_json, created_at
                FROM workflow_definition
                WHERE tenant_id = :tenantId
                ORDER BY created_at DESC, name ASC, version DESC
                """;
        return jdbc.query(sql, new MapSqlParameterSource("tenantId", tenantId), rowMapper);
    }
}
