package com.aiops.backend.enums;

// Niveau de criticité métier d'un incident sur l'activité de l'entreprise
// (distinct de la sévérité technique et de la priorité de traitement)
public enum BusinessCriticality {
    LOW,
    MEDIUM,
    HIGH,
    CRITICAL
}
