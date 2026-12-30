package com.aiops.backend.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

// Requête d'enregistrement d'une intervention technique sur un incident en cours
public record CreateInterventionRequest(
        @NotNull(message = "L'identifiant du technicien est obligatoire")
        Long technicianId,

        @NotBlank(message = "Le diagnostic est obligatoire")
        String diagnosis,

        @NotBlank(message = "Les actions réalisées sont obligatoires")
        String actionsTaken,

        @NotBlank(message = "Le rapport d'intervention est obligatoire")
        String report,

        @NotBlank(message = "L'auteur de l'action est obligatoire")
        @Size(max = 100, message = "L'auteur de l'action ne doit pas dépasser 100 caractères")
        String performedBy
) {
}
