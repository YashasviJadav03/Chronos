package io.chronos.api.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.chronos.api.controller.WorkflowDefinitionController;
import io.chronos.api.error.ApiError;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.Order;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Component
@Order(2)
public class RateLimitFilter extends OncePerRequestFilter {

    private static final DefaultRedisScript<Long> TOKEN_BUCKET_SCRIPT = new DefaultRedisScript<>("""
            local key = KEYS[1]
            local capacity = tonumber(ARGV[1])
            local refillRate = tonumber(ARGV[2])
            local nowMs = tonumber(ARGV[3])
            local data = redis.call('HMGET', key, 'tokens', 'ts')
            local tokens = tonumber(data[1])
            local ts = tonumber(data[2])
            if tokens == nil then
              tokens = capacity
              ts = nowMs
            else
              local elapsed = math.max(0, nowMs - ts) / 1000.0
              tokens = math.min(capacity, tokens + elapsed * refillRate)
              ts = nowMs
            end
            if tokens < 1.0 then
              redis.call('HMSET', key, 'tokens', tokens, 'ts', ts)
              redis.call('PEXPIRE', key, 60000)
              return 0
            end
            tokens = tokens - 1.0
            redis.call('HMSET', key, 'tokens', tokens, 'ts', ts)
            redis.call('PEXPIRE', key, 60000)
            return 1
            """, Long.class);

    private final StringRedisTemplate redis;
    private final boolean enabled;
    private final int capacity;
    private final int refillPerSecond;
    private final ObjectMapper mapper = new ObjectMapper();

    public RateLimitFilter(
            StringRedisTemplate redis,
            @Value("${chronos.ratelimit.enabled:false}") boolean enabled,
            @Value("${chronos.ratelimit.capacity:50}") int capacity,
            @Value("${chronos.ratelimit.refill-per-second:20}") int refillPerSecond
    ) {
        this.redis = redis;
        this.enabled = enabled;
        this.capacity = capacity;
        this.refillPerSecond = refillPerSecond;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        if (!enabled || !request.getRequestURI().startsWith("/api/v1/")) {
            filterChain.doFilter(request, response);
            return;
        }
        AuthPrincipal p = (AuthPrincipal) request.getAttribute(SecurityFilter.ATTR_PRINCIPAL);
        String tenantKey = p != null ? p.tenantId().toString() : WorkflowDefinitionController.DEFAULT_TENANT_ID.toString();
        Long allowed = redis.execute(
                TOKEN_BUCKET_SCRIPT,
                List.of("chronos:rl:" + tenantKey),
                String.valueOf(capacity),
                String.valueOf(refillPerSecond),
                String.valueOf(Instant.now().toEpochMilli())
        );
        if (allowed == null || allowed == 0L) {
            response.setStatus(429);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            mapper.writeValue(response.getWriter(),
                    new ApiError("RATE_LIMITED", "Tenant rate limit exceeded", UUID.randomUUID().toString(), List.of()));
            return;
        }
        filterChain.doFilter(request, response);
    }
}
