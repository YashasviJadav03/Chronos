package io.chronos.api.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class AuthService {

    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;
    private final byte[] jwtSecret;
    private final ObjectMapper mapper = new ObjectMapper();

    public AuthService(
            NamedParameterJdbcTemplate jdbc,
            Clock clock,
            @Value("${chronos.auth.jwt-secret:change-me-local-dev-jwt-secret-min-32-chars}") String secret
    ) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.jwtSecret = secret.getBytes(StandardCharsets.UTF_8);
    }

    public void ensureTenant(UUID tenantId, String name) {
        jdbc.update("""
                INSERT INTO tenant (id, name)
                VALUES (:id, :name)
                ON CONFLICT (id) DO NOTHING
                """, new MapSqlParameterSource("id", tenantId).addValue("name", name));
    }

    public String createApiKey(UUID tenantId, String role, Instant expiresAt) {
        ensureTenant(tenantId, "tenant-" + tenantId.toString().substring(0, 8));
        String rawKey = "chk_" + UUID.randomUUID().toString().replace("-", "");
        String hash = sha256(rawKey);
        jdbc.update("""
                INSERT INTO api_key (id, tenant_id, key_hash, key_prefix, role, expires_at)
                VALUES (:id, :tenantId, :hash, :prefix, :role, :expiresAt)
                """, new MapSqlParameterSource()
                .addValue("id", UUID.randomUUID())
                .addValue("tenantId", tenantId)
                .addValue("hash", hash)
                .addValue("prefix", rawKey.substring(0, 8))
                .addValue("role", role)
                .addValue("expiresAt", expiresAt == null ? null : OffsetDateTime.ofInstant(expiresAt, ZoneOffset.UTC)));
        return rawKey;
    }

    public Optional<AuthPrincipal> verifyApiKey(String rawKey) {
        if (rawKey == null || rawKey.isBlank()) {
            return Optional.empty();
        }
        String hash = sha256(rawKey);
        Instant now = clock.instant();
        List<AuthPrincipal> rows = jdbc.query("""
                SELECT id, tenant_id, role, expires_at, revoked
                FROM api_key
                WHERE key_hash = :hash
                """, new MapSqlParameterSource("hash", hash), (rs, rowNum) -> {
            if (rs.getBoolean("revoked")) {
                return null;
            }
            OffsetDateTime exp = rs.getObject("expires_at", OffsetDateTime.class);
            if (exp != null && exp.toInstant().isBefore(now)) {
                return null;
            }
            return new AuthPrincipal(
                    "apikey:" + rs.getObject("id", UUID.class),
                    rs.getObject("tenant_id", UUID.class),
                    rs.getString("role")
            );
        });
        if (rows.isEmpty() || rows.get(0) == null) {
            return Optional.empty();
        }
        return Optional.of(rows.get(0));
    }

    public String issueJwt(String subject, UUID tenantId, String role, long ttlSeconds) {
        try {
            long exp = clock.instant().plusSeconds(ttlSeconds).getEpochSecond();
            String header = base64Url("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
            String payload = base64Url(mapper.writeValueAsBytes(Map.of(
                    "sub", subject,
                    "tenantId", tenantId.toString(),
                    "role", role,
                    "exp", exp
            )));
            String signingInput = header + "." + payload;
            String sig = base64Url(hmacSha256(signingInput));
            return signingInput + "." + sig;
        } catch (Exception e) {
            throw new IllegalStateException("Failed to issue JWT", e);
        }
    }

    @SuppressWarnings("unchecked")
    public Optional<AuthPrincipal> verifyJwt(String token) {
        try {
            String[] parts = token.split("\\.");
            if (parts.length != 3) {
                return Optional.empty();
            }
            String expectedSig = base64Url(hmacSha256(parts[0] + "." + parts[1]));
            if (!MessageDigest.isEqual(
                    expectedSig.getBytes(StandardCharsets.UTF_8),
                    parts[2].getBytes(StandardCharsets.UTF_8))) {
                return Optional.empty();
            }
            byte[] payloadBytes = Base64.getUrlDecoder().decode(parts[1]);
            Map<String, Object> claims = mapper.readValue(payloadBytes, Map.class);
            long exp = ((Number) claims.get("exp")).longValue();
            if (Instant.ofEpochSecond(exp).isBefore(clock.instant())) {
                return Optional.empty();
            }
            return Optional.of(new AuthPrincipal(
                    String.valueOf(claims.get("sub")),
                    UUID.fromString(String.valueOf(claims.get("tenantId"))),
                    String.valueOf(claims.get("role"))
            ));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    public void recordAudit(UUID tenantId, String actor, String action, String resourceType, String resourceId) {
        jdbc.update("""
                INSERT INTO audit_event (id, tenant_id, actor, action, resource_type, resource_id, occurred_at)
                VALUES (:id, :tenantId, :actor, :action, :type, :resId, :now)
                """, new MapSqlParameterSource()
                .addValue("id", UUID.randomUUID())
                .addValue("tenantId", tenantId)
                .addValue("actor", actor)
                .addValue("action", action)
                .addValue("type", resourceType)
                .addValue("resId", resourceId)
                .addValue("now", OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC)));
    }

    private byte[] hmacSha256(String input) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(jwtSecret, "HmacSHA256"));
        return mac.doFinal(input.getBytes(StandardCharsets.UTF_8));
    }

    private static String base64Url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String sha256(String raw) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
