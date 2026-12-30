package com.aiops.backend.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

// Requête de clôture technique (résolution) d'un incident pris en charge
public record ResolveIncidentRequest(
        @NotNull(message = "L'identifiant du technicien est obligatoire")
        Long technicianId,

        String diagnosis,

        String actionsTaken,

        @NotBlank(message = "Le rapport de résolution est obligatoire")
        String resolutionReport,

        @NotBlank(message = "L'auteur de l'action est obligatoire")
        @Size(max = 100, message = "L'auteur de l'action ne doit pas dépasser 100 caractères")
        String performedBy
) {
}
