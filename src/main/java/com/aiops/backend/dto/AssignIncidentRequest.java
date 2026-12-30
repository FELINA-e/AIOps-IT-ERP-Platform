package com.aiops.backend.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

// Requête d'affectation ou de réaffectation d'un incident à un technicien
public record AssignIncidentRequest(
        @NotNull(message = "L'identifiant du technicien est obligatoire")
        Long technicianId,

        @NotBlank(message = "L'auteur de l'action est obligatoire")
        @Size(max = 100, message = "L'auteur de l'action ne doit pas dépasser 100 caractères")
        String performedBy,

        @Size(max = 1000, message = "Le commentaire ne doit pas dépasser 1000 caractères")
        String comment
) {
}
