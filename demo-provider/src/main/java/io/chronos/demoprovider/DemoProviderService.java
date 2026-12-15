package io.chronos.demoprovider;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

@Service
public class DemoProviderService {

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper = new ObjectMapper();

    public DemoProviderService(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public Map<String, Object> executeIdempotentEffect(
            String effectKey,
            String operation,
            Map<String, Object> payload,
            Runnable businessMutation
    ) {
        String requestHash = hash(operation, payload);
        List<String> existing = jdbc.queryForList(
                "SELECT response_json::text FROM demo_effect WHERE effect_key = :key",
                new MapSqlParameterSource("key", effectKey), String.class);
        if (!existing.isEmpty()) {
            return parseMap(existing.get(0));
        }

        businessMutation.run();

        Map<String, Object> receipt = Map.of(
                "effectKey", effectKey,
                "operation", operation,
                "status", "APPLIED"
        );
        int inserted = jdbc.update("""
                INSERT INTO demo_effect (effect_key, request_hash, response_json)
                VALUES (:key, :hash, CAST(:resp AS jsonb))
                ON CONFLICT (effect_key) DO NOTHING
                """, new MapSqlParameterSource()
                .addValue("key", effectKey)
                .addValue("hash", requestHash)
                .addValue("resp", toJson(receipt)));
        if (inserted == 0) {
            String stored = jdbc.queryForObject(
                    "SELECT response_json::text FROM demo_effect WHERE effect_key = :key",
                    new MapSqlParameterSource("key", effectKey), String.class);
            return parseMap(stored);
        }
        return receipt;
    }

    @Transactional
    public Map<String, Object> reserveInventory(String effectKey, String sku, int qty) {
        return executeIdempotentEffect(effectKey, "inventory.reserve", Map.of("sku", sku, "qty", qty), () -> {
            int updated = jdbc.update("""
                    UPDATE demo_inventory
                    SET reserved = reserved + :qty, available = available - :qty
                    WHERE sku = :sku AND available >= :qty
                    """, new MapSqlParameterSource("sku", sku).addValue("qty", qty));
            if (updated == 0) {
                throw new IllegalStateException("Insufficient inventory for " + sku);
            }
        });
    }

    @Transactional
    public Map<String, Object> releaseInventory(String effectKey, String sku, int qty) {
        return executeIdempotentEffect(effectKey, "inventory.release", Map.of("sku", sku, "qty", qty), () -> {
            jdbc.update("""
                    UPDATE demo_inventory
                    SET reserved = GREATEST(0, reserved - :qty), available = available + :qty
                    WHERE sku = :sku
                    """, new MapSqlParameterSource("sku", sku).addValue("qty", qty));
        });
    }

    @Transactional
    public Map<String, Object> chargePayment(String effectKey, long amount) {
        return executeIdempotentEffect(effectKey, "payment.charge", Map.of("amount", amount), () -> {
            int updated = jdbc.update("""
                    UPDATE demo_account_balance
                    SET balance = balance - :amount
                    WHERE account_id = 'customer-1' AND balance >= :amount
                    """, new MapSqlParameterSource("amount", amount));
            if (updated == 0) {
                throw new IllegalStateException("Insufficient customer balance");
            }
            jdbc.update("""
                    UPDATE demo_account_balance
                    SET balance = balance + :amount
                    WHERE account_id = 'merchant'
                    """, new MapSqlParameterSource("amount", amount));
        });
    }

    @Transactional
    public Map<String, Object> refundPayment(String effectKey, long amount) {
        return executeIdempotentEffect(effectKey, "payment.refund", Map.of("amount", amount), () -> {
            jdbc.update("""
                    UPDATE demo_account_balance
                    SET balance = balance - :amount
                    WHERE account_id = 'merchant'
                    """, new MapSqlParameterSource("amount", amount));
            jdbc.update("""
                    UPDATE demo_account_balance
                    SET balance = balance + :amount
                    WHERE account_id = 'customer-1'
                    """, new MapSqlParameterSource("amount", amount));
        });
    }

    private String hash(String op, Map<String, Object> payload) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] bytes = md.digest((op + ":" + toJson(payload)).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(bytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private String toJson(Object obj) {
        try {
            return mapper.writeValueAsString(obj);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parseMap(String json) {
        try {
            return mapper.readValue(json, Map.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
