package com.aiops.backend.dto;

import com.aiops.backend.entity.IncidentHistory;
import com.aiops.backend.enums.HistoryAction;

import java.time.LocalDateTime;

// Représentation JSON d'une entrée d'historique d'incident
public record IncidentHistoryResponse(
        Long id,
        Long incidentId,
        HistoryAction action,
        String oldValue,
        String newValue,
        String comment,
        String performedBy,
        LocalDateTime performedAt
) {

    public static IncidentHistoryResponse fromEntity(IncidentHistory history) {
        return new IncidentHistoryResponse(
                history.getId(),
                history.getIncidentReferenceId(),
                history.getAction(),
                history.getOldValue(),
                history.getNewValue(),
                history.getComment(),
                history.getPerformedBy(),
                history.getPerformedAt()
        );
    }
}
