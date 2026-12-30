package com.aiops.backend.dto;

import com.aiops.backend.entity.Incident;
import com.aiops.backend.enums.BusinessCriticality;
import com.aiops.backend.enums.IncidentPriority;
import com.aiops.backend.enums.IncidentSeverity;
import com.aiops.backend.enums.IncidentStatus;

import java.time.LocalDateTime;

// Représentation JSON de la qualification ERP et du contexte d'un incident
public record ErpQualificationResponse(
        Long incidentId,
        String incidentTitle,
        IncidentSeverity severity,
        IncidentPriority priority,
        IncidentStatus status,
        String affectedService,
        String erpModule,
        String businessProcess,
        String businessImpact,
        BusinessCriticality businessCriticality,
        String justification,
        LocalDateTime qualifiedAt,
        String qualifiedBy,
        boolean qualified
) {

    public static ErpQualificationResponse fromEntity(Incident incident) {
        return new ErpQualificationResponse(
                incident.getId(),
                incident.getTitle(),
                incident.getSeverity(),
                incident.getPriority(),
                incident.getStatus(),
                incident.getAffectedService(),
                incident.getErpModule(),
                incident.getBusinessProcess(),
                incident.getBusinessImpact(),
                incident.getBusinessCriticality(),
                incident.getErpQualificationJustification(),
                incident.getErpQualifiedAt(),
                incident.getErpQualifiedBy(),
                isQualified(incident)
        );
    }

    public static boolean isQualified(Incident incident) {
        String module = incident.getErpModule();
        return incident.getErpQualifiedAt() != null
                && module != null
                && !module.isBlank()
                && !"NON_DETERMINE".equalsIgnoreCase(module.trim());
    }
}
