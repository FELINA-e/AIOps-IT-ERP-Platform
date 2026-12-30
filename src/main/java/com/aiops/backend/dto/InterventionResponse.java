package com.aiops.backend.dto;

import com.aiops.backend.entity.IncidentIntervention;

import java.time.LocalDateTime;

// Représentation JSON d'une intervention technique sur un incident
public record InterventionResponse(
        Long id,
        Long incidentId,
        TechnicianResponse technician,
        String diagnosis,
        String actionsTaken,
        String report,
        String performedBy,
        LocalDateTime interventionAt
) {

    public static InterventionResponse fromEntity(IncidentIntervention intervention) {
        return new InterventionResponse(
                intervention.getId(),
                intervention.getIncident().getId(),
                TechnicianResponse.fromEntity(intervention.getTechnician()),
                intervention.getDiagnosis(),
                intervention.getActionsTaken(),
                intervention.getReport(),
                intervention.getPerformedBy(),
                intervention.getInterventionAt()
        );
    }
}
