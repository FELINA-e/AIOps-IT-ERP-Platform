package com.aiops.backend.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

// Configuration centralisée des seuils et de la persistance du moteur de détection AIOps.
@ConfigurationProperties(prefix = "aiops.anomaly")
public class AnomalyDetectionProperties {

    // Nombre de vérifications consécutives en anomalie avant création d'un incident (anti faux positifs)
    private int consecutiveChecks = 2;

    // Ressources JVM et système (%)
    private double processCpuThresholdPercent = 80.0;
    private double systemCpuThresholdPercent = 85.0;
    private double criticalCpuThresholdPercent = 95.0;

    private double jvmMemoryThresholdPercent = 85.0;
    private double systemMemoryThresholdPercent = 90.0;
    private double criticalMemoryThresholdPercent = 95.0;

    private double diskFreeMinPercent = 10.0;
    private double criticalDiskFreePercent = 5.0;

    // Backend Spring Boot (HTTP)
    private double backendResponseTimeMs = 1500.0;
    private double criticalBackendResponseTimeMs = 3000.0;
    private double http5xxRateThresholdPercent = 5.0;
    private double criticalHttp5xxRateThresholdPercent = 20.0;
    private double httpErrorMinRequests = 5.0;

    // PostgreSQL et pool JDBC
    private double postgresConnectionsThresholdPercent = 80.0;
    private double criticalPostgresConnectionsThresholdPercent = 90.0;
    private int postgresConnectionsMaxCount = 80;
    private double dbPoolUsageThresholdPercent = 90.0;
    private int dbPoolPendingThreshold = 1;

    // Odoo 17 (latence /web/health en ms)
    private long odooResponseTimeMs = 2000L;
    private long criticalOdooResponseTimeMs = 4000L;

    // Règles métier ERP Odoo 17 - module SD (retards de livraison commandes clients)
    // Délai minimal (en minutes) après la date prévue/promise avant déclenchement HIGH (0 = strictement dépassée)
    private long odooSalesDelayGraceMinutes = 0L;
    // Seuil (en heures de retard) de passage de HIGH à CRITICAL (48h par défaut)
    private long odooSalesCriticalDelayHours = 48L;

    public int getConsecutiveChecks() {
        return Math.max(1, consecutiveChecks);
    }

    public void setConsecutiveChecks(int consecutiveChecks) {
        this.consecutiveChecks = consecutiveChecks;
    }

    public double getProcessCpuThresholdPercent() {
        return processCpuThresholdPercent;
    }

    public void setProcessCpuThresholdPercent(double processCpuThresholdPercent) {
        this.processCpuThresholdPercent = processCpuThresholdPercent;
    }

    public double getSystemCpuThresholdPercent() {
        return systemCpuThresholdPercent;
    }

    public void setSystemCpuThresholdPercent(double systemCpuThresholdPercent) {
        this.systemCpuThresholdPercent = systemCpuThresholdPercent;
    }

    public double getCriticalCpuThresholdPercent() {
        return criticalCpuThresholdPercent;
    }

    public void setCriticalCpuThresholdPercent(double criticalCpuThresholdPercent) {
        this.criticalCpuThresholdPercent = criticalCpuThresholdPercent;
    }

    public double getJvmMemoryThresholdPercent() {
        return jvmMemoryThresholdPercent;
    }

    public void setJvmMemoryThresholdPercent(double jvmMemoryThresholdPercent) {
        this.jvmMemoryThresholdPercent = jvmMemoryThresholdPercent;
    }

    public double getSystemMemoryThresholdPercent() {
        return systemMemoryThresholdPercent;
    }

    public void setSystemMemoryThresholdPercent(double systemMemoryThresholdPercent) {
        this.systemMemoryThresholdPercent = systemMemoryThresholdPercent;
    }

    public double getCriticalMemoryThresholdPercent() {
        return criticalMemoryThresholdPercent;
    }

    public void setCriticalMemoryThresholdPercent(double criticalMemoryThresholdPercent) {
        this.criticalMemoryThresholdPercent = criticalMemoryThresholdPercent;
    }

    public double getDiskFreeMinPercent() {
        return diskFreeMinPercent;
    }

    public void setDiskFreeMinPercent(double diskFreeMinPercent) {
        this.diskFreeMinPercent = diskFreeMinPercent;
    }

    public double getCriticalDiskFreePercent() {
        return criticalDiskFreePercent;
    }

    public void setCriticalDiskFreePercent(double criticalDiskFreePercent) {
        this.criticalDiskFreePercent = criticalDiskFreePercent;
    }

    public double getBackendResponseTimeMs() {
        return backendResponseTimeMs;
    }

    public void setBackendResponseTimeMs(double backendResponseTimeMs) {
        this.backendResponseTimeMs = backendResponseTimeMs;
    }

    public double getCriticalBackendResponseTimeMs() {
        return criticalBackendResponseTimeMs;
    }

    public void setCriticalBackendResponseTimeMs(double criticalBackendResponseTimeMs) {
        this.criticalBackendResponseTimeMs = criticalBackendResponseTimeMs;
    }

    public double getHttp5xxRateThresholdPercent() {
        return http5xxRateThresholdPercent;
    }

    public void setHttp5xxRateThresholdPercent(double http5xxRateThresholdPercent) {
        this.http5xxRateThresholdPercent = http5xxRateThresholdPercent;
    }

    public double getCriticalHttp5xxRateThresholdPercent() {
        return criticalHttp5xxRateThresholdPercent;
    }

    public void setCriticalHttp5xxRateThresholdPercent(double criticalHttp5xxRateThresholdPercent) {
        this.criticalHttp5xxRateThresholdPercent = criticalHttp5xxRateThresholdPercent;
    }

    public double getHttpErrorMinRequests() {
        return httpErrorMinRequests;
    }

    public void setHttpErrorMinRequests(double httpErrorMinRequests) {
        this.httpErrorMinRequests = httpErrorMinRequests;
    }

    public double getPostgresConnectionsThresholdPercent() {
        return postgresConnectionsThresholdPercent;
    }

    public void setPostgresConnectionsThresholdPercent(double postgresConnectionsThresholdPercent) {
        this.postgresConnectionsThresholdPercent = postgresConnectionsThresholdPercent;
    }

    public double getCriticalPostgresConnectionsThresholdPercent() {
        return criticalPostgresConnectionsThresholdPercent;
    }

    public void setCriticalPostgresConnectionsThresholdPercent(double criticalPostgresConnectionsThresholdPercent) {
        this.criticalPostgresConnectionsThresholdPercent = criticalPostgresConnectionsThresholdPercent;
    }

    public int getPostgresConnectionsMaxCount() {
        return postgresConnectionsMaxCount;
    }

    public void setPostgresConnectionsMaxCount(int postgresConnectionsMaxCount) {
        this.postgresConnectionsMaxCount = postgresConnectionsMaxCount;
    }

    public double getDbPoolUsageThresholdPercent() {
        return dbPoolUsageThresholdPercent;
    }

    public void setDbPoolUsageThresholdPercent(double dbPoolUsageThresholdPercent) {
        this.dbPoolUsageThresholdPercent = dbPoolUsageThresholdPercent;
    }

    public int getDbPoolPendingThreshold() {
        return dbPoolPendingThreshold;
    }

    public void setDbPoolPendingThreshold(int dbPoolPendingThreshold) {
        this.dbPoolPendingThreshold = dbPoolPendingThreshold;
    }

    public long getOdooResponseTimeMs() {
        return odooResponseTimeMs;
    }

    public void setOdooResponseTimeMs(long odooResponseTimeMs) {
        this.odooResponseTimeMs = odooResponseTimeMs;
    }

    public long getCriticalOdooResponseTimeMs() {
        return criticalOdooResponseTimeMs;
    }

    public void setCriticalOdooResponseTimeMs(long criticalOdooResponseTimeMs) {
        this.criticalOdooResponseTimeMs = criticalOdooResponseTimeMs;
    }

    public long getOdooSalesDelayGraceMinutes() {
        return Math.max(0L, odooSalesDelayGraceMinutes);
    }

    public void setOdooSalesDelayGraceMinutes(long odooSalesDelayGraceMinutes) {
        this.odooSalesDelayGraceMinutes = odooSalesDelayGraceMinutes;
    }

    public long getOdooSalesCriticalDelayHours() {
        return Math.max(1L, odooSalesCriticalDelayHours);
    }

    public void setOdooSalesCriticalDelayHours(long odooSalesCriticalDelayHours) {
        this.odooSalesCriticalDelayHours = odooSalesCriticalDelayHours;
    }
}
