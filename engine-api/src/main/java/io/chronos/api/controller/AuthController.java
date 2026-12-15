package io.chronos.api.controller;

import io.chronos.api.security.AuthPrincipal;
import io.chronos.api.security.AuthService;
import io.chronos.api.security.SecurityFilter;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/demo-token")
    @ConditionalOnProperty(name = "chronos.auth.demo-login-enabled", havingValue = "true", matchIfMissing = true)
    public Map<String, Object> issueDemoToken(@RequestBody(required = false) Map<String, Object> body) {
        UUID tenantId = WorkflowDefinitionController.DEFAULT_TENANT_ID;
        authService.ensureTenant(tenantId, "default");
        String role = body != null && body.get("role") != null ? String.valueOf(body.get("role")) : "OPERATOR";
        if (!"VIEWER".equals(role) && !"OPERATOR".equals(role) && !"ADMIN".equals(role)) {
            role = "OPERATOR";
        }
        String token = authService.issueJwt("demo-operator", tenantId, role, 86_400);
        return Map.of(
                "token", token,
                "tenantId", tenantId.toString(),
                "role", role,
                "expiresInSeconds", 86_400
        );
    }

    @PostMapping("/keys")
    public Map<String, Object> createApiKey(HttpServletRequest req, @RequestBody(required = false) Map<String, Object> body) {
        AuthPrincipal p = (AuthPrincipal) req.getAttribute(SecurityFilter.ATTR_PRINCIPAL);
        UUID tenantId = p != null ? p.tenantId() : WorkflowDefinitionController.DEFAULT_TENANT_ID;
        String role = body != null && body.get("role") != null ? String.valueOf(body.get("role")) : "OPERATOR";
        long ttlDays = body != null && body.get("ttlDays") instanceof Number n ? n.longValue() : 30L;
        String rawKey = authService.createApiKey(tenantId, role, Instant.now().plusSeconds(ttlDays * 86_400));
        return Map.of("apiKey", rawKey, "role", role, "tenantId", tenantId.toString());
    }

    @GetMapping("/me")
    public Map<String, Object> me(HttpServletRequest req) {
        AuthPrincipal p = (AuthPrincipal) req.getAttribute(SecurityFilter.ATTR_PRINCIPAL);
        if (p == null) {
            return Map.of(
                    "authenticated", false,
                    "actor", "anonymous-local",
                    "tenantId", WorkflowDefinitionController.DEFAULT_TENANT_ID.toString(),
                    "role", "ADMIN"
            );
        }
        return Map.of(
                "authenticated", true,
                "actor", p.actor(),
                "tenantId", p.tenantId().toString(),
                "role", p.role()
        );
    }
}
