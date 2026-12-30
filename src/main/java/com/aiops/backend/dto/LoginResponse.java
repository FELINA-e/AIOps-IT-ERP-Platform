package com.aiops.backend.dto;

import java.time.Instant;

// Réponse d'authentification réussie contenant le jeton JWT et le profil utilisateur
public record LoginResponse(
        String token,
        String tokenType,
        Instant expiresAt,
        UserProfileResponse user
) {
}
