package com.aiops.backend.enums;

// Catalogue centralisé des types d'anomalies réellement observables par le moteur AIOps.
// Chaque type possède une clé stable (type + service affecté) évitant toute collision
// d'anti-doublon ou de fausse auto-résolution entre anomalies distinctes d'un même service.
public enum AnomalyType {

    // Backend Spring Boot
    BACKEND_UNAVAILABLE("AIops Backend", "Backend indisponible", true),
    HIGH_RESPONSE_TIME("AIops Backend", "Temps de réponse backend élevé", false),
    HIGH_HTTP_ERROR_RATE("AIops Backend", "Taux d'erreurs HTTP 5xx élevé", false),

    // Ressources JVM & système
    HIGH_CPU("CPU", "Utilisation CPU élevée", true),
    CPU_HIGH("System CPU", "Utilisation CPU système élevée", false),
    HIGH_MEMORY("JVM Memory", "Utilisation mémoire élevée", true),
    MEMORY_HIGH("System Memory", "Utilisation mémoire RAM élevée", false),
    DISK_LOW("Disk Space", "Espace disque disponible insuffisant", false),

    // Base de données PostgreSQL
    POSTGRES_UNAVAILABLE("PostgreSQL", "PostgreSQL indisponible", true),
    DB_CONNECTIONS_HIGH("PostgreSQL", "Nombre de connexions PostgreSQL élevé", false),
    DB_POOL_SATURATED("PostgreSQL", "Saturation du pool de connexions JDBC", false),

    // ERP Odoo 17 (environnement de test)
    ODOO_UNAVAILABLE("Odoo 17", "Odoo 17 indisponible", true),
    ODOO_SLOW("Odoo 17", "Temps de réponse Odoo 17 élevé", false),

    // Processus métier ERP Odoo 17 (modules MM et SD)
    STOCK_CRITICALLY_LOW("Odoo Purchase", "Stock critique (MM)", false),
    SALES_ORDER_DELAYED("Odoo Sales", "Commande client en retard (SD)", false);

    private final String affectedService;
    private final String defaultTitle;
    private final boolean legacyPrimary;

    AnomalyType(String affectedService, String defaultTitle, boolean legacyPrimary) {
        this.affectedService = affectedService;
        this.defaultTitle = defaultTitle;
        this.legacyPrimary = legacyPrimary;
    }

    public String getAffectedService() {
        return affectedService;
    }

    public String getDefaultTitle() {
        return defaultTitle;
    }

    // Indique le type historique principal d'un service pour rester compatible avec
    // les incidents créés avant la Phase 11 (où anomaly_type vaut NULL en base).
    public boolean isLegacyPrimary() {
        return legacyPrimary;
    }
}
