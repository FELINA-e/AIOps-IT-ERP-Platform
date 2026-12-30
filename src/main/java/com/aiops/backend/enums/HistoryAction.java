package com.aiops.backend.enums;

// Types d'événements tracés dans l'historique d'un incident
public enum HistoryAction {
    CREATED,
    STATUS_CHANGED,
    ASSIGNED,
    REASSIGNED,
    PRIORITY_CHANGED,
    TAKEN_IN_CHARGE,
    INTERVENTION_ADDED,
    RESOLVED,
    ERP_QUALIFIED,
    ERP_QUALIFICATION_UPDATED,
    AUTO_RESOLVED,
    DELETED
}
