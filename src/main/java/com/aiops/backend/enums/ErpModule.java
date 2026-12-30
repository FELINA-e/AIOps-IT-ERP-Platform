package com.aiops.backend.enums;

// Modules ERP reconnus par la plateforme AIOps
public enum ErpModule {
    MM,
    SD,
    FI,
    TRANSVERSAL,
    NON_DETERMINE;

    // Parse et valide un code de module ERP (insensible à la casse)
    public static ErpModule fromValue(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Le module ERP est obligatoire");
        }

        String normalized = value.trim().toUpperCase();
        try {
            return ErpModule.valueOf(normalized);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException(
                    "Module ERP invalide : '" + value
                            + "'. Valeurs autorisées : MM, SD, FI, TRANSVERSAL, NON_DETERMINE"
            );
        }
    }

    // Indique si le module exige un processus métier explicitement renseigné
    public boolean requiresBusinessProcess() {
        return this != NON_DETERMINE;
    }
}
