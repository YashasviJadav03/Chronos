package io.chronos.api.security;

import java.util.UUID;

public record AuthPrincipal(String actor, UUID tenantId, String role) {
    public boolean canRead() {
        return "ADMIN".equals(role) || "OPERATOR".equals(role) || "VIEWER".equals(role);
    }

    public boolean canOperate() {
        return "ADMIN".equals(role) || "OPERATOR".equals(role);
    }

    public boolean isAdmin() {
        return "ADMIN".equals(role);
    }
}
