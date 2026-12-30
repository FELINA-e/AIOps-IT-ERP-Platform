package com.aiops.backend.dto;

import com.aiops.backend.entity.Technician;

// Représentation JSON d'un technicien IT
public record TechnicianResponse(
        Long id,
        String name,
        String email,
        boolean active
) {

    public static TechnicianResponse fromEntity(Technician technician) {
        return new TechnicianResponse(
                technician.getId(),
                technician.getName(),
                technician.getEmail(),
                technician.isActive()
        );
    }
}
