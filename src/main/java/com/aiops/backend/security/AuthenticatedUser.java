package com.aiops.backend.security;

import com.aiops.backend.enums.UserRole;

import java.time.Instant;

// Identité vérifiée extraite du jeton JWT et placée dans le SecurityContext
public record AuthenticatedUser(
        Long userId,
        String email,
        String fullName,
        UserRole role,
        Long technicianId,
        String tokenId,
        Instant expiresAt
) {

    public boolean hasRole(UserRole expectedRole) {
        return this.role == expectedRole;
    }
}
