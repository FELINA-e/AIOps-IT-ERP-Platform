package com.aiops.backend.service;

import com.aiops.backend.config.AnomalyDetectionProperties;
import com.aiops.backend.enums.AnomalyType;
import com.aiops.backend.enums.IncidentSeverity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.stream.Collectors;

// Moteur centralisé de détection automatique des anomalies IT & ERP (Phases 11 et MM/SD).
// Évalue les métriques réelles (Prometheus/Actuator, cAdvisor, PostgreSQL Exporter, Odoo 17 Health & JSON-RPC),
// applique les seuils configurables et la persistance multi-vérifications, évite les doublons par couple
// (service, type) ou par clé d'entité métier (MM/SD) et résout automatiquement uniquement les incidents NEW.
@Service
public class AnomalyDetectionService {

    private static final Logger logger = LoggerFactory.getLogger(AnomalyDetectionService.class);
    private static final DateTimeFormatter DISPLAY_UTC_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'");

    private final PrometheusService prometheusService;
    private final IncidentService incidentService;
    private final OdooHealthService odooHealthService;
    private final OdooErpClientService odooErpClientService;
    private final PostgresHealthService postgresHealthService;
    private final AnomalyDetectionProperties properties;
    private final Clock clock;

    // Compteur de vérifications consécutives en anomalie par clé stable :
    // - règles globales : AnomalyType.name()
    // - règles métier par entité (MM/SD) : anomalyKey (ex : STOCK_CRITICALLY_LOW:PRODUCT:20:ORDERPOINT:4)
    private final Map<String, AtomicInteger> consecutiveBreaches = new ConcurrentHashMap<>();

    // Mémorisation légère en mémoire d'une coupure totale de la base PostgreSQL partagée,
    // afin de tracer honnêtement l'incident au rétablissement sans prétendre l'avoir persisté pendant la coupure.
    private final AtomicReference<LocalDateTime> pendingPostgresOutageSince = new AtomicReference<>();
    private final AtomicReference<String> pendingPostgresOutageMessage = new AtomicReference<>();

    @Autowired
    public AnomalyDetectionService(
            PrometheusService prometheusService,
            IncidentService incidentService,
            OdooHealthService odooHealthService,
            OdooErpClientService odooErpClientService,
            PostgresHealthService postgresHealthService,
            AnomalyDetectionProperties properties) {

        this(prometheusService, incidentService, odooHealthService, odooErpClientService,
                postgresHealthService, properties, Clock.systemUTC());
    }

    AnomalyDetectionService(
            PrometheusService prometheusService,
            IncidentService incidentService,
            OdooHealthService odooHealthService,
            OdooErpClientService odooErpClientService,
            PostgresHealthService postgresHealthService,
            AnomalyDetectionProperties properties,
            Clock clock) {

        this.prometheusService = prometheusService;
        this.incidentService = incidentService;
        this.odooHealthService = odooHealthService;
        this.odooErpClientService = odooErpClientService;
        this.postgresHealthService = postgresHealthService;
        this.properties = properties;
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    // Synchronisé afin d'éviter toute concurrence entre le scheduler périodique et un appel manuel /detect
    // (garantit l'atomicité des compteurs de confirmation et de la déduplication par entité).
    public synchronized List<Map<String, Object>> detectAnomalies() {

        List<Map<String, Object>> anomalies = new ArrayList<>();
        boolean dbPersistenceAvailable = true;
        boolean odooHealthy = true;

        // 1. Disponibilité et métriques du backend Spring Boot + ressources JVM/système (Prometheus)
        try {
            evaluateBackendAvailability(anomalies);
            evaluateProcessCpu(anomalies);
            evaluateSystemCpu(anomalies);
            evaluateJvmMemory(anomalies);
            evaluateSystemMemory(anomalies);
            evaluateDiskSpace(anomalies);
            evaluateBackendResponseTime(anomalies);
            evaluateBackendHttp5xxRate(anomalies);
        } catch (ResourceAccessException ex) {
            logger.warn("Prometheus temporairement inaccessible lors de l'analyse système/backend : {}",
                    ex.getMessage());
        }

        // 2. Disponibilité et latence d'Odoo 17 (environnement de test port 8070)
        if (odooHealthService.isEnabled()) {
            odooHealthy = evaluateOdooHealthAndLatency(anomalies);
        }

        // 3. Disponibilité PostgreSQL + connexions + pool JDBC
        if (postgresHealthService.isEnabled()) {
            dbPersistenceAvailable = evaluatePostgresAvailability(anomalies);
        }

        if (dbPersistenceAvailable) {
            try {
                evaluatePostgresConnections(anomalies);
                evaluateDbPoolSaturation(anomalies);
            } catch (ResourceAccessException ex) {
                logger.warn("Prometheus temporairement inaccessible lors de l'analyse connexions/pool PostgreSQL : {}",
                        ex.getMessage());
            }
        }

        // 4. Règles métier ERP Odoo 17 (MM & SD) — isolées l'une de l'autre et jamais exécutées si Odoo est indisponible
        if (odooHealthy && dbPersistenceAvailable) {
            if (odooErpClientService.isMmEnabled()) {
                try {
                    evaluateOdooLowStock(anomalies);
                } catch (Exception ex) {
                    logger.warn("Échec du contrôle ERP MM (STOCK_CRITICALLY_LOW) — aucune création ni auto-résolution effectuée : {}",
                            ex.getMessage());
                }
            }

            if (odooErpClientService.isSdEnabled()) {
                try {
                    evaluateOdooDelayedSalesOrders(anomalies);
                } catch (Exception ex) {
                    logger.warn("Échec du contrôle ERP SD (SALES_ORDER_DELAYED) — aucune création ni auto-résolution effectuée : {}",
                            ex.getMessage());
                }
            }
        }

        // 5. Création automatique des incidents persistables (anti-doublon stable par clé d'entité ou couple service+type)
        for (Map<String, Object> anomaly : anomalies) {
            boolean persistable = Boolean.TRUE.equals(anomaly.get("persisted")) && dbPersistenceAvailable;
            if (!persistable) {
                anomaly.put("persisted", false);
                continue;
            }

            String code = anomaly.get("code").toString();
            String title = anomaly.get("description").toString();
            String severity = anomaly.get("severity").toString();
            String affectedService = anomaly.get("affectedService").toString();
            String anomalyKey = anomaly.get("anomalyKey") != null ? anomaly.get("anomalyKey").toString() : null;
            String customBusinessImpact = anomaly.get("businessImpact") != null
                    ? anomaly.get("businessImpact").toString()
                    : null;
            String technicalDetail = anomaly.get("technicalDetail") != null
                    ? anomaly.get("technicalDetail").toString()
                    : "Valeur observée : " + anomaly.get("observedValue");

            try {
                incidentService.createAutomaticIncident(
                        title,
                        "Détection automatique AIOps. Code : " + code + ". " + technicalDetail,
                        IncidentSeverity.valueOf(severity),
                        affectedService,
                        code,
                        anomalyKey,
                        customBusinessImpact
                );
            } catch (Exception ex) {
                anomaly.put("persisted", false);
                logger.error("Impossible de persister l'incident automatique {} : {}", code, ex.getMessage());
            }
        }

        return anomalies;
    }

    // ---------- Évaluation des règles ----------

    private void evaluateBackendAvailability(List<Map<String, Object>> anomalies) {
        Double backendValue = extractValue(prometheusService.getBackendStatus());
        if (backendValue == null) {
            return;
        }
        if (backendValue == 0.0) {
            if (confirmBreach(AnomalyType.BACKEND_UNAVAILABLE)) {
                anomalies.add(createAnomaly(
                        AnomalyType.BACKEND_UNAVAILABLE,
                        IncidentSeverity.CRITICAL,
                        backendValue,
                        "La cible Prometheus aiops-backend retourne up = 0.",
                        true
                ));
            }
        } else if (backendValue == 1.0) {
            resolveAndReset(AnomalyType.BACKEND_UNAVAILABLE);
        }
    }

    private void evaluateProcessCpu(List<Map<String, Object>> anomalies) {
        Double cpuValue = extractValue(prometheusService.getCpuUsagePercent());
        if (cpuValue == null) {
            return;
        }
        if (cpuValue >= properties.getProcessCpuThresholdPercent()) {
            if (confirmBreach(AnomalyType.HIGH_CPU)) {
                IncidentSeverity severity = cpuValue >= properties.getCriticalCpuThresholdPercent()
                        ? IncidentSeverity.CRITICAL
                        : IncidentSeverity.HIGH;
                anomalies.add(createAnomaly(
                        AnomalyType.HIGH_CPU,
                        severity,
                        round2(cpuValue),
                        String.format(Locale.US,
                                "CPU processus JVM à %.2f %% (seuil : %.1f %%).",
                                cpuValue, properties.getProcessCpuThresholdPercent()),
                        true
                ));
            }
        } else {
            resolveAndReset(AnomalyType.HIGH_CPU);
        }
    }

    private void evaluateSystemCpu(List<Map<String, Object>> anomalies) {
        Double systemCpu = queryDoubleSafely(prometheusService::getSystemCpuUsagePercent);
        String sourceLabel = "system_cpu_usage (Actuator)";
        if (systemCpu == null) {
            systemCpu = queryDoubleSafely(prometheusService::getDockerHostCpuUsagePercent);
            sourceLabel = "container_cpu_usage_seconds_total (cAdvisor)";
        }
        if (systemCpu == null) {
            return;
        }
        if (systemCpu >= properties.getSystemCpuThresholdPercent()) {
            if (confirmBreach(AnomalyType.CPU_HIGH)) {
                IncidentSeverity severity = systemCpu >= properties.getCriticalCpuThresholdPercent()
                        ? IncidentSeverity.CRITICAL
                        : IncidentSeverity.HIGH;
                anomalies.add(createAnomaly(
                        AnomalyType.CPU_HIGH,
                        severity,
                        round2(systemCpu),
                        String.format(Locale.US,
                                "CPU système hôte à %.2f %% via %s (seuil : %.1f %%).",
                                systemCpu, sourceLabel, properties.getSystemCpuThresholdPercent()),
                        true
                ));
            }
        } else {
            resolveAndReset(AnomalyType.CPU_HIGH);
        }
    }

    private void evaluateJvmMemory(List<Map<String, Object>> anomalies) {
        Double memoryValue = extractValue(prometheusService.getHeapMemoryUsagePercent());
        if (memoryValue == null) {
            return;
        }
        if (memoryValue >= properties.getJvmMemoryThresholdPercent()) {
            if (confirmBreach(AnomalyType.HIGH_MEMORY)) {
                IncidentSeverity severity = memoryValue >= properties.getCriticalMemoryThresholdPercent()
                        ? IncidentSeverity.CRITICAL
                        : IncidentSeverity.HIGH;
                anomalies.add(createAnomaly(
                        AnomalyType.HIGH_MEMORY,
                        severity,
                        round2(memoryValue),
                        String.format(Locale.US,
                                "Mémoire Heap JVM utilisée à %.2f %% (seuil : %.1f %%).",
                                memoryValue, properties.getJvmMemoryThresholdPercent()),
                        true
                ));
            }
        } else {
            resolveAndReset(AnomalyType.HIGH_MEMORY);
        }
    }

    private void evaluateSystemMemory(List<Map<String, Object>> anomalies) {
        Double hostMemPct = queryDoubleSafely(prometheusService::getHostMemoryUsagePercent);
        if (hostMemPct == null) {
            return;
        }
        if (hostMemPct >= properties.getSystemMemoryThresholdPercent()) {
            if (confirmBreach(AnomalyType.MEMORY_HIGH)) {
                IncidentSeverity severity = hostMemPct >= properties.getCriticalMemoryThresholdPercent()
                        ? IncidentSeverity.CRITICAL
                        : IncidentSeverity.HIGH;
                anomalies.add(createAnomaly(
                        AnomalyType.MEMORY_HIGH,
                        severity,
                        round2(hostMemPct),
                        String.format(Locale.US,
                                "Mémoire RAM hôte Docker (cAdvisor working_set / machine_memory_bytes) à %.2f %% (seuil : %.1f %%).",
                                hostMemPct, properties.getSystemMemoryThresholdPercent()),
                        true
                ));
            }
        } else {
            resolveAndReset(AnomalyType.MEMORY_HIGH);
        }
    }

    private void evaluateDiskSpace(List<Map<String, Object>> anomalies) {
        Double diskFreePct = queryDoubleSafely(prometheusService::getDiskFreePercent);
        if (diskFreePct == null) {
            return;
        }
        if (diskFreePct <= properties.getDiskFreeMinPercent()) {
            if (confirmBreach(AnomalyType.DISK_LOW)) {
                IncidentSeverity severity = diskFreePct <= properties.getCriticalDiskFreePercent()
                        ? IncidentSeverity.CRITICAL
                        : IncidentSeverity.HIGH;
                anomalies.add(createAnomaly(
                        AnomalyType.DISK_LOW,
                        severity,
                        round2(diskFreePct),
                        String.format(Locale.US,
                                "Espace disque disponible tombé à %.2f %% (seuil minimal : %.1f %%).",
                                diskFreePct, properties.getDiskFreeMinPercent()),
                        true
                ));
            }
        } else {
            resolveAndReset(AnomalyType.DISK_LOW);
        }
    }

    private void evaluateBackendResponseTime(List<Map<String, Object>> anomalies) {
        Double avgResponseMs = queryDoubleSafely(prometheusService::getBackendAvgResponseTimeMs);
        if (avgResponseMs == null) {
            return;
        }
        if (avgResponseMs >= properties.getBackendResponseTimeMs()) {
            if (confirmBreach(AnomalyType.HIGH_RESPONSE_TIME)) {
                IncidentSeverity severity = avgResponseMs >= properties.getCriticalBackendResponseTimeMs()
                        ? IncidentSeverity.CRITICAL
                        : IncidentSeverity.HIGH;
                anomalies.add(createAnomaly(
                        AnomalyType.HIGH_RESPONSE_TIME,
                        severity,
                        round2(avgResponseMs),
                        String.format(Locale.US,
                                "Temps de réponse HTTP moyen du backend à %.1f ms sur 5 min (seuil : %.0f ms).",
                                avgResponseMs, properties.getBackendResponseTimeMs()),
                        true
                ));
            }
        } else {
            resolveAndReset(AnomalyType.HIGH_RESPONSE_TIME);
        }
    }

    private void evaluateBackendHttp5xxRate(List<Map<String, Object>> anomalies) {
        Double reqCount = queryDoubleSafely(prometheusService::getBackendHttpRequestCount5m);
        Double rate5xx = queryDoubleSafely(prometheusService::getBackendHttp5xxRatePercent);
        if (reqCount == null || rate5xx == null) {
            return;
        }
        // Éviter de déclencher un incident sur une requête isolée (volume minimal requis)
        if (reqCount < properties.getHttpErrorMinRequests()) {
            return;
        }
        if (rate5xx >= properties.getHttp5xxRateThresholdPercent()) {
            if (confirmBreach(AnomalyType.HIGH_HTTP_ERROR_RATE)) {
                IncidentSeverity severity = rate5xx >= properties.getCriticalHttp5xxRateThresholdPercent()
                        ? IncidentSeverity.CRITICAL
                        : IncidentSeverity.HIGH;
                anomalies.add(createAnomaly(
                        AnomalyType.HIGH_HTTP_ERROR_RATE,
                        severity,
                        round2(rate5xx),
                        String.format(Locale.US,
                                "Taux d'erreurs HTTP 5xx à %.2f %% sur %.0f requêtes (seuil : %.1f %%).",
                                rate5xx, reqCount, properties.getHttp5xxRateThresholdPercent()),
                        true
                ));
            }
        } else {
            resolveAndReset(AnomalyType.HIGH_HTTP_ERROR_RATE);
        }
    }

    private boolean evaluateOdooHealthAndLatency(List<Map<String, Object>> anomalies) {
        OdooHealthService.OdooHealthStatus odooStatus = odooHealthService.checkHealth();
        if (odooStatus == null) {
            return false;
        }

        if (!odooStatus.healthy()) {
            // Réinitialiser la série ODOO_SLOW sans auto-résoudre une lenteur ni les incidents MM/SD pendant une panne franche
            resetStreak(AnomalyType.ODOO_SLOW);
            if (confirmBreach(AnomalyType.ODOO_UNAVAILABLE)) {
                anomalies.add(createAnomaly(
                        AnomalyType.ODOO_UNAVAILABLE,
                        IncidentSeverity.CRITICAL,
                        odooStatus.message(),
                        "Sonde Odoo 17 (/web/health) en échec : " + odooStatus.message(),
                        true
                ));
            }
            return false;
        }

        // Odoo 17 est joignable et sain : résoudre une éventuelle panne ODOO_UNAVAILABLE
        resolveAndReset(AnomalyType.ODOO_UNAVAILABLE);

        // Vérifier le temps de réponse d'Odoo 17 (source directe OdooHealthService)
        long responseMs = odooStatus.responseTimeMs();
        if (responseMs >= properties.getOdooResponseTimeMs()) {
            if (confirmBreach(AnomalyType.ODOO_SLOW)) {
                IncidentSeverity severity = responseMs >= properties.getCriticalOdooResponseTimeMs()
                        ? IncidentSeverity.CRITICAL
                        : IncidentSeverity.HIGH;
                anomalies.add(createAnomaly(
                        AnomalyType.ODOO_SLOW,
                        severity,
                        responseMs,
                        String.format(Locale.US,
                                "Temps de réponse Odoo 17 (/web/health) à %d ms (seuil : %d ms).",
                                responseMs, properties.getOdooResponseTimeMs()),
                        true
                ));
            }
        } else {
            resolveAndReset(AnomalyType.ODOO_SLOW);
        }

        return true;
    }

    private boolean evaluatePostgresAvailability(List<Map<String, Object>> anomalies) {
        PostgresHealthService.PostgresHealthStatus pgStatus = postgresHealthService.checkHealth();
        if (pgStatus == null) {
            return true;
        }

        if (!pgStatus.healthy()) {
            boolean canPersist = pgStatus.persistenceAvailable();
            if (confirmBreach(AnomalyType.POSTGRES_UNAVAILABLE)) {
                if (!canPersist) {
                    pendingPostgresOutageSince.compareAndSet(null, pgStatus.checkedAt());
                    pendingPostgresOutageMessage.set(pgStatus.message());
                    logger.error(
                            "PostgreSQL inaccessible (base partagée) : anomalie détectée mais non persistable tant que la base reste hors ligne. Détail : {}",
                            pgStatus.message()
                    );
                }
                anomalies.add(createAnomaly(
                        AnomalyType.POSTGRES_UNAVAILABLE,
                        IncidentSeverity.CRITICAL,
                        pgStatus.message(),
                        "Sonde PostgreSQL en échec : " + pgStatus.message(),
                        canPersist
                ));
            }
            return canPersist;
        }

        // Si une coupure totale de la base partagée a eu lieu, tracer l'épisode au rétablissement
        LocalDateTime outageStart = pendingPostgresOutageSince.getAndSet(null);
        String outageDetail = pendingPostgresOutageMessage.getAndSet(null);
        if (outageStart != null) {
            incidentService.createAutomaticIncident(
                    AnomalyType.POSTGRES_UNAVAILABLE.getDefaultTitle(),
                    "Détection automatique AIOps. Coupure PostgreSQL observée depuis "
                            + outageStart + " (enregistrée au rétablissement de la base partagée). "
                            + "Détail : " + outageDetail,
                    IncidentSeverity.CRITICAL,
                    AnomalyType.POSTGRES_UNAVAILABLE.getAffectedService(),
                    AnomalyType.POSTGRES_UNAVAILABLE.name()
            );
        }
        resolveAndReset(AnomalyType.POSTGRES_UNAVAILABLE);
        return true;
    }

    private void evaluatePostgresConnections(List<Map<String, Object>> anomalies) {
        Double usagePct = queryDoubleSafely(prometheusService::getPostgresConnectionUsagePercent);
        Double activeCount = queryDoubleSafely(prometheusService::getPostgresActiveConnections);
        if (usagePct == null && activeCount == null) {
            return;
        }

        boolean pctExceeded = usagePct != null
                && usagePct >= properties.getPostgresConnectionsThresholdPercent();
        boolean countExceeded = activeCount != null
                && activeCount >= properties.getPostgresConnectionsMaxCount();

        if (pctExceeded || countExceeded) {
            if (confirmBreach(AnomalyType.DB_CONNECTIONS_HIGH)) {
                boolean isCritical = (usagePct != null
                        && usagePct >= properties.getCriticalPostgresConnectionsThresholdPercent())
                        || (activeCount != null
                        && activeCount >= properties.getPostgresConnectionsMaxCount() * 1.15);
                IncidentSeverity severity = isCritical ? IncidentSeverity.CRITICAL : IncidentSeverity.HIGH;
                Object observed = usagePct != null ? round2(usagePct) : Math.round(activeCount);
                String detail = usagePct != null && activeCount != null
                        ? String.format(Locale.US,
                        "Connexions PostgreSQL à %.0f (%.1f %% de max_connections, seuil : %.1f %% ou %d).",
                        activeCount, usagePct,
                        properties.getPostgresConnectionsThresholdPercent(),
                        properties.getPostgresConnectionsMaxCount())
                        : (usagePct != null
                        ? String.format(Locale.US,
                        "Utilisation des connexions PostgreSQL à %.1f %% (seuil : %.1f %%).",
                        usagePct, properties.getPostgresConnectionsThresholdPercent())
                        : String.format(Locale.US,
                        "Nombre de connexions PostgreSQL à %.0f (seuil : %d).",
                        activeCount, properties.getPostgresConnectionsMaxCount()));

                anomalies.add(createAnomaly(
                        AnomalyType.DB_CONNECTIONS_HIGH,
                        severity,
                        observed,
                        detail,
                        true
                ));
            }
        } else {
            resolveAndReset(AnomalyType.DB_CONNECTIONS_HIGH);
        }
    }

    private void evaluateDbPoolSaturation(List<Map<String, Object>> anomalies) {
        Double pending = queryDoubleSafely(prometheusService::getDbPoolPendingConnections);
        Double usagePct = queryDoubleSafely(prometheusService::getDbPoolUsagePercent);
        if (pending == null && usagePct == null) {
            return;
        }

        boolean pendingExceeded = pending != null && pending >= properties.getDbPoolPendingThreshold();
        boolean usageExceeded = usagePct != null && usagePct >= properties.getDbPoolUsageThresholdPercent();

        if (pendingExceeded || usageExceeded) {
            if (confirmBreach(AnomalyType.DB_POOL_SATURATED)) {
                IncidentSeverity severity = (pending != null && pending >= 5.0)
                        ? IncidentSeverity.CRITICAL
                        : IncidentSeverity.HIGH;
                String detail = String.format(Locale.US,
                        "Saturation pool HikariCP (en attente : %s, utilisation : %s %%).",
                        pending != null ? String.valueOf(Math.round(pending)) : "N/A",
                        usagePct != null ? String.format(Locale.US, "%.1f", usagePct) : "N/A");
                Object observed = pendingExceeded ? Math.round(pending) : round2(usagePct);
                anomalies.add(createAnomaly(
                        AnomalyType.DB_POOL_SATURATED,
                        severity,
                        observed,
                        detail,
                        true
                ));
            }
        } else {
            resolveAndReset(AnomalyType.DB_POOL_SATURATED);
        }
    }

    // ---------- Règle métier ERP MM : STOCK_CRITICALLY_LOW (exclusivement règles de réapprovisionnement Odoo) ----------

    private void evaluateOdooLowStock(List<Map<String, Object>> anomalies) {
        List<OdooErpClientService.OrderpointSnapshot> orderpoints =
                odooErpClientService.fetchActiveOrderpoints();
        if (orderpoints == null) {
            throw new OdooErpClientService.OdooErpAccessException(
                    "Liste des règles de réapprovisionnement Odoo nulle");
        }

        Set<String> activeBreachedKeys = new HashSet<>();
        Set<String> incompleteKeys = new HashSet<>();

        for (OdooErpClientService.OrderpointSnapshot op : orderpoints) {
            if (op == null) {
                throw new OdooErpClientService.OdooErpAccessException(
                        "Entrée nulle dans la liste des règles de réapprovisionnement Odoo");
            }

            // Règle métier stricte : uniquement les règles actives, avec product_min_qty > 0 et produit stockable actif
            if (!op.active() || op.minQty() <= 0.0 || !op.productActive()) {
                continue;
            }
            if (!"product".equalsIgnoreCase(op.productDetailedType())) {
                continue;
            }

            String anomalyKey = buildStockAnomalyKey(op.productId(), op.orderpointId());

            if (op.orderpointId() <= 0 || op.productId() <= 0
                    || op.productName() == null || op.productName().isBlank()
                    || !Double.isFinite(op.qtyOnHand()) || !Double.isFinite(op.minQty())) {
                incompleteKeys.add(anomalyKey);
                logger.warn("Règle de réapprovisionnement Odoo incomplète ignorée : {}", anomalyKey);
                continue;
            }

            // Quantité retenue : stock.warehouse.orderpoint.qty_on_hand (quantité physique en stock dans l'entrepôt/emplacement de la règle)
            // Condition stricte : qty_on_hand < product_min_qty (si égalité -> aucun incident)
            if (op.qtyOnHand() < op.minQty()) {
                activeBreachedKeys.add(anomalyKey);

                if (confirmBreach(anomalyKey, AnomalyType.STOCK_CRITICALLY_LOW)) {
                    IncidentSeverity severity = op.qtyOnHand() <= 0.0
                            ? IncidentSeverity.CRITICAL
                            : IncidentSeverity.HIGH;
                    double deficit = Math.max(0.0, op.minQty() - op.qtyOnHand());

                    String refSuffix = (op.productReference() != null && !op.productReference().isBlank())
                            ? " [" + op.productReference() + "]"
                            : "";
                    String warehouseLabel = (op.warehouseName() != null && !op.warehouseName().isBlank())
                            ? op.warehouseName()
                            : "Entrepôt non spécifié";
                    String locationSuffix = (op.locationName() != null && !op.locationName().isBlank())
                            ? " (" + op.locationName() + ")"
                            : "";

                    String title = String.format(Locale.US,
                            "Stock critique : %s%s - %s",
                            op.productName(), refSuffix, warehouseLabel);

                    String detail = String.format(Locale.US,
                            "Produit : %s%s (ID produit : %d). "
                                    + "Règle de réapprovisionnement : %s (ID : %d). "
                                    + "Entrepôt : %s%s. "
                                    + "Quantité physique disponible (qty_on_hand) : %.2f | "
                                    + "Seuil minimal (product_min_qty) : %.2f | "
                                    + "Déficit constaté : %.2f (prévisionnel : %.2f).",
                            op.productName(), refSuffix, op.productId(),
                            op.orderpointName(), op.orderpointId(),
                            warehouseLabel, locationSuffix,
                            op.qtyOnHand(), op.minQty(), deficit, op.qtyForecast());

                    String businessImpact = String.format(Locale.US,
                            "Risque de rupture d'approvisionnement sur le produit %s%s (entrepôt %s) : "
                                    + "stock disponible %.2f inférieur au seuil minimal %.2f (déficit : %.2f).",
                            op.productName(), refSuffix, warehouseLabel,
                            op.qtyOnHand(), op.minQty(), deficit);

                    anomalies.add(createEntityAnomaly(
                            AnomalyType.STOCK_CRITICALLY_LOW,
                            anomalyKey,
                            title,
                            severity,
                            round2(op.qtyOnHand()),
                            detail,
                            businessImpact,
                            true
                    ));
                }
            } else {
                resetStreak(anomalyKey);
            }
        }

        // Résolution automatique ciblée UNIQUEMENT pour les incidents NEW dont le stock est redevenu suffisant
        List<String> openNewKeys = incidentService.findResolvableEntityAnomalyKeys(
                AnomalyType.STOCK_CRITICALLY_LOW.name());
        for (String openKey : openNewKeys) {
            if (!activeBreachedKeys.contains(openKey) && !incompleteKeys.contains(openKey)) {
                resetStreak(openKey);
                incidentService.resolveAutomaticIncidentByKey(
                        openKey,
                        AnomalyType.STOCK_CRITICALLY_LOW.name(),
                        "Résolution automatique AIOps [STOCK_CRITICALLY_LOW] : "
                                + "stock disponible redevenu conforme au seuil minimal Odoo (" + openKey + ")"
                );
            }
        }

        cleanupStaleEntityStreaks(AnomalyType.STOCK_CRITICALLY_LOW.name() + ":", activeBreachedKeys);
    }

    // ---------- Règle métier ERP SD : SALES_ORDER_DELAYED (commandes confirmées non livrées et en retard) ----------

    private void evaluateOdooDelayedSalesOrders(List<Map<String, Object>> anomalies) {
        List<OdooErpClientService.SalesOrderSnapshot> orders =
                odooErpClientService.fetchConfirmedUndeliveredSalesOrders();
        if (orders == null) {
            throw new OdooErpClientService.OdooErpAccessException(
                    "Liste des commandes clients Odoo nulle");
        }

        LocalDateTime nowUtc = LocalDateTime.now(clock);
        long graceMinutes = properties.getOdooSalesDelayGraceMinutes();
        long criticalDelayHours = properties.getOdooSalesCriticalDelayHours();

        Set<String> activeBreachedKeys = new HashSet<>();
        Set<String> incompleteKeys = new HashSet<>();

        for (OdooErpClientService.SalesOrderSnapshot order : orders) {
            if (order == null) {
                throw new OdooErpClientService.OdooErpAccessException(
                        "Entrée nulle dans la liste des commandes clients Odoo");
            }

            // 1. Exclure les devis, commandes annulées et commandes déjà totalement livrées (ou sans livraison physique)
            if (!"sale".equalsIgnoreCase(order.state())) {
                continue;
            }
            if (order.deliveryStatus() == null || order.deliveryStatus().isBlank()
                    || "full".equalsIgnoreCase(order.deliveryStatus())) {
                continue;
            }

            String anomalyKey = buildSalesOrderAnomalyKey(order.orderId());
            if (order.orderId() <= 0 || order.orderName() == null || order.orderName().isBlank()) {
                incompleteKeys.add(anomalyKey);
                logger.warn("Commande client Odoo incomplète ignorée : {}", anomalyKey);
                continue;
            }

            List<OdooErpClientService.PickingSnapshot> pickings =
                    order.pickings() != null ? order.pickings() : List.of();
            List<OdooErpClientService.PickingSnapshot> openOutgoingPickings = pickings.stream()
                    .filter(p -> p != null
                            && !"done".equalsIgnoreCase(p.state())
                            && !"cancel".equalsIgnoreCase(p.state())
                            && (p.pickingTypeCode() == null || "outgoing".equalsIgnoreCase(p.pickingTypeCode())))
                    .toList();

            // Si des transferts sortants existent et sont tous déjà terminés ou annulés, la livraison est close
            boolean hasAnyOutgoingPicking = pickings.stream()
                    .anyMatch(p -> p != null
                            && (p.pickingTypeCode() == null || "outgoing".equalsIgnoreCase(p.pickingTypeCode())));
            if (hasAnyOutgoingPicking && openOutgoingPickings.isEmpty()) {
                continue;
            }

            // 2. Résolution de la date de livraison exploitable :
            //    - Priorité 1 : date promise au client (commitment_date)
            //    - Priorité 2 : date limite ou planifiée du transfert sortant ouvert (stock.picking)
            //    - Priorité 3 : date prévue (expected_date) uniquement si délai commercial > 0 (expected_date > date_order)
            PlannedDeliveryDate resolvedDate = resolveExploitableDeliveryDate(order, openOutgoingPickings);
            if (resolvedDate == null) {
                // Commande sans date de livraison exploitable : ignorée (jamais en retard du seul fait de son ancienneté)
                resetStreak(anomalyKey);
                continue;
            }

            Duration delay = Duration.between(resolvedDate.plannedDateUtc(), nowUtc);
            long delayMinutes = delay.toMinutes();
            boolean isOverdue = graceMinutes <= 0
                    ? nowUtc.isAfter(resolvedDate.plannedDateUtc())
                    : delayMinutes >= graceMinutes;

            if (isOverdue) {
                activeBreachedKeys.add(anomalyKey);

                if (confirmBreach(anomalyKey, AnomalyType.SALES_ORDER_DELAYED)) {
                    long delayHours = Math.max(0L, delay.toHours());
                    IncidentSeverity severity = delayHours >= criticalDelayHours
                            ? IncidentSeverity.CRITICAL
                            : IncidentSeverity.HIGH;

                    String customer = (order.partnerName() != null && !order.partnerName().isBlank())
                            ? order.partnerName()
                            : "Client non spécifié";
                    String delayFormatted = formatDelay(delay);
                    String plannedFormatted = resolvedDate.plannedDateUtc().format(DISPLAY_UTC_FORMATTER);
                    String promisedFragment = order.commitmentDateUtc() != null
                            ? "Date promise (commitment_date) : " + order.commitmentDateUtc().format(DISPLAY_UTC_FORMATTER) + ". "
                            : "Date promise : non renseignée. ";
                    String pickingsFragment = openOutgoingPickings.isEmpty()
                            ? ""
                            : " Transferts ouverts : " + openOutgoingPickings.stream()
                                    .map(p -> p.name() + " [" + p.state() + "]")
                                    .collect(Collectors.joining(", ")) + ".";

                    String title = String.format(Locale.US,
                            "Commande client en retard : %s (%s)",
                            order.orderName(), customer);

                    String detail = String.format(Locale.US,
                            "Commande : %s (ID : %d). Client : %s. "
                                    + "Date de livraison retenue (%s) : %s. %s"
                                    + "État de livraison : %s. Retard constaté : %s (seuil critique : %dh).%s",
                            order.orderName(), order.orderId(), customer,
                            resolvedDate.sourceLabel(), plannedFormatted, promisedFragment,
                            order.deliveryStatus(), delayFormatted, criticalDelayHours, pickingsFragment);

                    String businessImpact = String.format(Locale.US,
                            "Retard de livraison (%s) sur la commande client confirmée %s (%s), "
                                    + "statut de livraison '%s', impactant l'engagement commercial et la satisfaction client.",
                            delayFormatted, order.orderName(), customer, order.deliveryStatus());

                    anomalies.add(createEntityAnomaly(
                            AnomalyType.SALES_ORDER_DELAYED,
                            anomalyKey,
                            title,
                            severity,
                            delayFormatted,
                            detail,
                            businessImpact,
                            true
                    ));
                }
            } else {
                resetStreak(anomalyKey);
            }
        }

        // Résolution automatique ciblée UNIQUEMENT pour les incidents NEW dont la commande est livrée ou n'est plus en retard
        List<String> openNewKeys = incidentService.findResolvableEntityAnomalyKeys(
                AnomalyType.SALES_ORDER_DELAYED.name());
        for (String openKey : openNewKeys) {
            if (!activeBreachedKeys.contains(openKey) && !incompleteKeys.contains(openKey)) {
                resetStreak(openKey);
                incidentService.resolveAutomaticIncidentByKey(
                        openKey,
                        AnomalyType.SALES_ORDER_DELAYED.name(),
                        "Résolution automatique AIOps [SALES_ORDER_DELAYED] : "
                                + "livraison terminée ou retard résorbé dans Odoo (" + openKey + ")"
                );
            }
        }

        cleanupStaleEntityStreaks(AnomalyType.SALES_ORDER_DELAYED.name() + ":", activeBreachedKeys);
    }

    private record PlannedDeliveryDate(LocalDateTime plannedDateUtc, String sourceLabel) {
    }

    private PlannedDeliveryDate resolveExploitableDeliveryDate(
            OdooErpClientService.SalesOrderSnapshot order,
            List<OdooErpClientService.PickingSnapshot> openOutgoingPickings) {

        if (order.commitmentDateUtc() != null) {
            return new PlannedDeliveryDate(order.commitmentDateUtc(), "date promise commitment_date");
        }

        LocalDateTime earliestPickingDate = null;
        for (OdooErpClientService.PickingSnapshot pk : openOutgoingPickings) {
            // Sous Odoo 17, lorsque commitment_date n'est pas renseignée, date_deadline peut reprendre date_order
            // alors que scheduled_date porte la véritable date de livraison planifiée du transfert.
            LocalDateTime candidate = pk.scheduledDateUtc();
            if (candidate != null && (earliestPickingDate == null || candidate.isBefore(earliestPickingDate))) {
                earliestPickingDate = candidate;
            }
        }
        if (earliestPickingDate != null) {
            return new PlannedDeliveryDate(earliestPickingDate, "date planifiée stock.picking.scheduled_date");
        }

        // expected_date n'est retenu en repli que s'il traduit un délai commercial explicite (> date_order)
        if (order.expectedDateUtc() != null
                && (order.dateOrderUtc() == null || order.expectedDateUtc().isAfter(order.dateOrderUtc()))) {
            return new PlannedDeliveryDate(order.expectedDateUtc(), "date prévue expected_date");
        }

        return null;
    }

    private String formatDelay(Duration delay) {
        long totalMinutes = Math.max(1L, delay.toMinutes());
        long days = totalMinutes / (24 * 60);
        long hours = (totalMinutes % (24 * 60)) / 60;
        long minutes = totalMinutes % 60;
        if (days > 0) {
            return String.format(Locale.US, "%dj %dh (%dh)", days, hours, totalMinutes / 60);
        }
        if (hours > 0) {
            return String.format(Locale.US, "%dh %dmin", hours, minutes);
        }
        return String.format(Locale.US, "%dmin", totalMinutes);
    }

    static String buildStockAnomalyKey(long productId, long orderpointId) {
        return AnomalyType.STOCK_CRITICALLY_LOW.name()
                + ":PRODUCT:" + productId
                + ":ORDERPOINT:" + orderpointId;
    }

    static String buildSalesOrderAnomalyKey(long orderId) {
        return AnomalyType.SALES_ORDER_DELAYED.name() + ":ORDER:" + orderId;
    }

    // ---------- Persistance anti-faux-positifs & résolution ciblée ----------

    private boolean confirmBreach(AnomalyType type) {
        return confirmBreach(type.name(), type);
    }

    private boolean confirmBreach(String streakKey, AnomalyType type) {
        int streak = consecutiveBreaches
                .computeIfAbsent(streakKey, ignored -> new AtomicInteger(0))
                .incrementAndGet();
        int required = properties.getConsecutiveChecks();
        if (streak < required) {
            logger.info("Anomalie transitoire {} [{}] observée ({}/{}) — en attente de confirmation.",
                    type.name(), streakKey, streak, required);
            return false;
        }
        return true;
    }

    private void resetStreak(AnomalyType type) {
        resetStreak(type.name());
    }

    private void resetStreak(String streakKey) {
        AtomicInteger counter = consecutiveBreaches.get(streakKey);
        if (counter != null) {
            counter.set(0);
        }
    }

    private void cleanupStaleEntityStreaks(String keyPrefix, Set<String> activeKeys) {
        consecutiveBreaches.keySet().removeIf(k -> k.startsWith(keyPrefix) && !activeKeys.contains(k));
    }

    private void resolveAndReset(AnomalyType type) {
        resetStreak(type);
        incidentService.resolveAutomaticIncident(type.getAffectedService(), type.name());
    }

    // Réinitialise les compteurs de persistance en mémoire (utile pour l'isolation des tests)
    public void resetDetectionState() {
        consecutiveBreaches.clear();
        pendingPostgresOutageSince.set(null);
        pendingPostgresOutageMessage.set(null);
    }

    // Vue en lecture seule des seuils configurés et des séries en cours (aucun secret exposé)
    public Map<String, Object> getRulesSummary() {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("consecutiveChecksRequired", properties.getConsecutiveChecks());

        Map<String, Object> thresholds = new LinkedHashMap<>();
        thresholds.put("processCpuThresholdPercent", properties.getProcessCpuThresholdPercent());
        thresholds.put("systemCpuThresholdPercent", properties.getSystemCpuThresholdPercent());
        thresholds.put("jvmMemoryThresholdPercent", properties.getJvmMemoryThresholdPercent());
        thresholds.put("systemMemoryThresholdPercent", properties.getSystemMemoryThresholdPercent());
        thresholds.put("diskFreeMinPercent", properties.getDiskFreeMinPercent());
        thresholds.put("backendResponseTimeMs", properties.getBackendResponseTimeMs());
        thresholds.put("http5xxRateThresholdPercent", properties.getHttp5xxRateThresholdPercent());
        thresholds.put("httpErrorMinRequests", properties.getHttpErrorMinRequests());
        thresholds.put("postgresConnectionsThresholdPercent", properties.getPostgresConnectionsThresholdPercent());
        thresholds.put("postgresConnectionsMaxCount", properties.getPostgresConnectionsMaxCount());
        thresholds.put("dbPoolUsageThresholdPercent", properties.getDbPoolUsageThresholdPercent());
        thresholds.put("dbPoolPendingThreshold", properties.getDbPoolPendingThreshold());
        thresholds.put("odooResponseTimeMs", properties.getOdooResponseTimeMs());
        thresholds.put("odooSalesDelayGraceMinutes", properties.getOdooSalesDelayGraceMinutes());
        thresholds.put("odooSalesCriticalDelayHours", properties.getOdooSalesCriticalDelayHours());
        thresholds.put("odooErpMmEnabled", odooErpClientService.isMmEnabled());
        thresholds.put("odooErpSdEnabled", odooErpClientService.isSdEnabled());
        summary.put("thresholds", thresholds);

        Map<AnomalyType, Integer> streaks = new EnumMap<>(AnomalyType.class);
        for (AnomalyType type : AnomalyType.values()) {
            int value = resolveCurrentStreakForType(type);
            streaks.put(type, value);
        }
        summary.put("currentConsecutiveBreaches", streaks);
        return summary;
    }

    private int resolveCurrentStreakForType(AnomalyType type) {
        AtomicInteger direct = consecutiveBreaches.get(type.name());
        if (direct != null) {
            return direct.get();
        }
        String prefix = type.name() + ":";
        int maxEntityStreak = 0;
        for (Map.Entry<String, AtomicInteger> entry : consecutiveBreaches.entrySet()) {
            if (entry.getKey().startsWith(prefix)) {
                maxEntityStreak = Math.max(maxEntityStreak, entry.getValue().get());
            }
        }
        return maxEntityStreak;
    }

    // ---------- Utilitaires Prometheus ----------

    private Double queryDoubleSafely(Supplier<Map> supplier) {
        try {
            return extractValue(supplier.get());
        } catch (ResourceAccessException ex) {
            throw ex;
        } catch (Exception ex) {
            logger.debug("Lecture métrique Prometheus ignorée : {}", ex.getMessage());
            return null;
        }
    }

    // Extraction de la valeur numérique retournée par Prometheus (ignore NaN / Infinity)
    private Double extractValue(Map response) {

        if (response == null) {
            return null;
        }

        Object dataObj = response.get("data");
        if (!(dataObj instanceof Map<?, ?> data)) {
            return null;
        }

        Object resultObj = data.get("result");
        if (!(resultObj instanceof List<?> result) || result.isEmpty()) {
            return null;
        }

        Object firstObj = result.get(0);
        if (!(firstObj instanceof Map<?, ?> firstResult)) {
            return null;
        }

        Object valueObject = firstResult.get("value");
        if (!(valueObject instanceof List<?> value) || value.size() < 2) {
            return null;
        }

        try {
            double parsed = Double.parseDouble(value.get(1).toString());
            return Double.isFinite(parsed) ? parsed : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private Map<String, Object> createAnomaly(
            AnomalyType type,
            IncidentSeverity severity,
            Object value,
            String technicalDetail,
            boolean persisted) {

        Map<String, Object> anomaly = new LinkedHashMap<>();
        anomaly.put("code", type.name());
        anomaly.put("description", type.getDefaultTitle());
        anomaly.put("severity", severity.name());
        anomaly.put("affectedService", type.getAffectedService());
        anomaly.put("observedValue", value == null ? "Unavailable" : value);
        anomaly.put("technicalDetail", technicalDetail);
        anomaly.put("detected", true);
        anomaly.put("persisted", persisted);
        return anomaly;
    }

    private Map<String, Object> createEntityAnomaly(
            AnomalyType type,
            String anomalyKey,
            String title,
            IncidentSeverity severity,
            Object value,
            String technicalDetail,
            String businessImpact,
            boolean persisted) {

        Map<String, Object> anomaly = createAnomaly(type, severity, value, technicalDetail, persisted);
        anomaly.put("description", title);
        anomaly.put("anomalyKey", anomalyKey);
        anomaly.put("businessImpact", businessImpact);
        return anomaly;
    }
}
