package com.aiops.backend.dto;

import com.aiops.backend.enums.BusinessCriticality;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

// Requête de qualification ou de modification de qualification ERP par le Consultant ERP
public record ErpQualificationRequest(
        @NotBlank(message = "Le module ERP est obligatoire")
        String erpModule,

        @Size(max = 150, message = "Le processus métier ne doit pas dépasser 150 caractères")
        String businessProcess,

        @NotBlank(message = "L'impact métier est obligatoire")
        String businessImpact,

        @NotNull(message = "La criticité métier est obligatoire")
        BusinessCriticality businessCriticality,

        @NotBlank(message = "La justification de la qualification est obligatoire")
        @Size(max = 2000, message = "La justification ne doit pas dépasser 2000 caractères")
        String justification,

        @NotBlank(message = "L'auteur de la qualification est obligatoire")
        @Size(max = 100, message = "L'auteur de la qualification ne doit pas dépasser 100 caractères")
        String performedBy
) {
}
