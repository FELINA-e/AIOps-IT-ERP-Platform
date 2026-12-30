package com.aiops.backend.dto;

import com.aiops.backend.enums.IncidentPriority;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

// Requête de modification de la priorité d'un incident
public record UpdatePriorityRequest(
        @NotNull(message = "La priorité est obligatoire")
        IncidentPriority priority,

        @NotBlank(message = "L'auteur de l'action est obligatoire")
        @Size(max = 100, message = "L'auteur de l'action ne doit pas dépasser 100 caractères")
        String performedBy,

        @Size(max = 1000, message = "Le commentaire ne doit pas dépasser 1000 caractères")
        String comment
) {
}
