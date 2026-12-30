package com.aiops.backend.dto;

import com.aiops.backend.entity.Incident;
import com.aiops.backend.enums.BusinessCriticality;
import com.aiops.backend.enums.IncidentPriority;
import com.aiops.backend.enums.IncidentSeverity;
import com.aiops.backend.enums.IncidentStatus;

import java.time.LocalDateTime;

// Vue DTO dédiée à l'espace Consultant ERP (informations techniques + métier)
public record ErpIncidentSummaryResponse(
        Long id,
        String title,
        String description,
        IncidentSeverity severity,
        IncidentPriority priority,
        IncidentStatus status,
        String affectedService,
        LocalDateTime detectedAt,
        LocalDateTime resolvedAt,
        String erpModule,
        String businessProcess,
        String businessImpact,
        BusinessCriticality businessCriticality,
        String justification,
        LocalDateTime qualifiedAt,
        String qualifiedBy,
        boolean qualified,
        TechnicianResponse assignedTechnician
) {

    public static ErpIncidentSummaryResponse fromEntity(Incident incident) {
        return new ErpIncidentSummaryResponse(
                incident.getId(),
                incident.getTitle(),
                incident.getDescription(),
                incident.getSeverity(),
                incident.getPriority(),
                incident.getStatus(),
                incident.getAffectedService(),
                incident.getDetectedAt(),
                incident.getResolvedAt(),
                incident.getErpModule(),
                incident.getBusinessProcess(),
                incident.getBusinessImpact(),
                incident.getBusinessCriticality(),
                incident.getErpQualificationJustification(),
                incident.getErpQualifiedAt(),
                incident.getErpQualifiedBy(),
                ErpQualificationResponse.isQualified(incident),
                incident.getAssignedTechnician() != null
                        ? TechnicianResponse.fromEntity(incident.getAssignedTechnician())
                        : null
        );
    }
}
