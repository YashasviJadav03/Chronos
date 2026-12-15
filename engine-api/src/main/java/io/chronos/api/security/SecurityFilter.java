package io.chronos.api.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.chronos.api.error.ApiError;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Component
@Order(1)
public class SecurityFilter extends OncePerRequestFilter {

    public static final String ATTR_PRINCIPAL = "chronos.principal";

    private final AuthService authService;
    private final boolean authEnabled;
    private final ObjectMapper mapper = new ObjectMapper();

    public SecurityFilter(
            AuthService authService,
            @Value("${chronos.auth.enabled:false}") boolean authEnabled
    ) {
        this.authService = authService;
        this.authEnabled = authEnabled;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        if (!authEnabled) {
            filterChain.doFilter(request, response);
            return;
        }
        String path = request.getRequestURI();
        if (path.startsWith("/actuator") || path.startsWith("/internal/") || path.equals("/api/v1/auth/demo-token")) {
            filterChain.doFilter(request, response);
            return;
        }
        if (!path.startsWith("/api/v1/")) {
            filterChain.doFilter(request, response);
            return;
        }

        Optional<AuthPrincipal> principal = Optional.empty();
        String authHeader = request.getHeader("Authorization");
        String apiKey = request.getHeader("X-API-Key");

        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            principal = authService.verifyJwt(authHeader.substring(7).trim());
        } else if (apiKey != null && !apiKey.isBlank()) {
            principal = authService.verifyApiKey(apiKey.trim());
        }

        if (principal.isEmpty()) {
            writeError(response, 401, "UNAUTHENTICATED", "Missing, invalid, or expired credentials");
            return;
        }

        AuthPrincipal p = principal.get();
        String method = request.getMethod();
        boolean allowed = switch (method) {
            case "GET" -> p.canRead();
            case "POST" -> path.endsWith("/intervene") ? p.isAdmin() : p.canOperate();
            default -> p.isAdmin();
        };
        if (!allowed) {
            writeError(response, 403, "FORBIDDEN", "Insufficient role for operation: " + p.role());
            return;
        }

        request.setAttribute(ATTR_PRINCIPAL, p);
        filterChain.doFilter(request, response);
    }

    private void writeError(HttpServletResponse response, int status, String code, String message) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        mapper.writeValue(response.getWriter(),
                new ApiError(code, message, UUID.randomUUID().toString(), List.of()));
    }
}
