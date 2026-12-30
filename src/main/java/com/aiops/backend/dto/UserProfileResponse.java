package com.aiops.backend.dto;

import com.aiops.backend.entity.UserAccount;
import com.aiops.backend.enums.UserRole;

// Profil public de l'utilisateur authentifié (aucun hash ni mot de passe exposé)
public record UserProfileResponse(
        Long id,
        String fullName,
        String email,
        UserRole role,
        boolean active,
        TechnicianResponse technician
) {

    public static UserProfileResponse fromEntity(UserAccount account) {
        return new UserProfileResponse(
                account.getId(),
                account.getFullName(),
                account.getEmail(),
                account.getRole(),
                account.isActive(),
                account.getTechnician() != null
                        ? TechnicianResponse.fromEntity(account.getTechnician())
                        : null
        );
    }
}
