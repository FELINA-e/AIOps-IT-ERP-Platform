package com.aiops.backend.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

// Service vérifiant la disponibilité de PostgreSQL (sonde JDBC + métriques postgres_exporter si actives)
@Service
public class PostgresHealthService {

    public static final String SERVICE_NAME = "PostgreSQL";

    private static final int VALIDATION_TIMEOUT_SECONDS = 3;

    private final DataSource dataSource;
    private final PrometheusService prometheusService;
    private final boolean enabled;

    public record PostgresHealthStatus(
            String service,
            boolean healthy,
            String status,
            String database,
            boolean persistenceAvailable,
            Double prometheusPgUp,
            Double activeConnections,
            long responseTimeMs,
            String message,
            LocalDateTime checkedAt
    ) {
    }

    public PostgresHealthService(
            DataSource dataSource,
            PrometheusService prometheusService,
            @Value("${aiops.postgres.monitoring.enabled:true}") boolean enabled) {

        this.dataSource = dataSource;
        this.prometheusService = prometheusService;
        this.enabled = enabled;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public PostgresHealthStatus checkHealth() {
        long startNanos = System.nanoTime();
        LocalDateTime checkedAt = LocalDateTime.now();

        boolean jdbcUp = false;
        String databaseName = null;
        String jdbcError = null;

        try (Connection connection = dataSource.getConnection()) {
            jdbcUp = connection.isValid(VALIDATION_TIMEOUT_SECONDS);
            if (jdbcUp) {
                try (Statement stmt = connection.createStatement();
                     ResultSet rs = stmt.executeQuery("SELECT current_database()")) {
                    if (rs.next()) {
                        databaseName = rs.getString(1);
                    }
                } catch (Exception ignored) {
                    // Compatibilité H2 si current_database() n'est pas résolu
                    databaseName = connection.getCatalog();
                }
            } else {
                jdbcError = "Connexion JDBC PostgreSQL invalide";
            }
        } catch (Exception ex) {
            jdbcError = "Base PostgreSQL inaccessible : " + ex.getMessage();
        }

        long durationMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);

        // Lecture optionnelle de postgres_exporter via Prometheus (ne bloque jamais en cas d'arrêt Prometheus)
        Double pgUp = readPrometheusMetricSafely(prometheusService::getPostgresUp);
        Double activeConnections = readPrometheusMetricSafely(prometheusService::getPostgresActiveConnections);

        boolean exporterReportsDown = pgUp != null && pgUp == 0.0;
        boolean healthy = jdbcUp && !exporterReportsDown;

        String message;
        if (healthy) {
            message = "PostgreSQL opérationnel"
                    + (databaseName != null ? " (base : " + databaseName + ")" : "");
        } else if (!jdbcUp) {
            message = jdbcError
                    + " — Limite architecturale : la base partagée étant inaccessible, "
                    + "l'incident ne peut pas être persisté tant que PostgreSQL n'est pas rétabli.";
        } else {
            message = "postgres_exporter signale PostgreSQL indisponible (pg_up = 0)";
        }

        return new PostgresHealthStatus(
                SERVICE_NAME,
                healthy,
                healthy ? "UP" : "DOWN",
                databaseName,
                jdbcUp,
                pgUp,
                activeConnections,
                durationMs,
                message,
                checkedAt
        );
    }

    private Double readPrometheusMetricSafely(java.util.function.Supplier<Map> supplier) {
        try {
            Map response = supplier.get();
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
            if (!(firstObj instanceof Map<?, ?> first)) {
                return null;
            }
            Object valueObj = first.get("value");
            if (!(valueObj instanceof List<?> values) || values.size() < 2) {
                return null;
            }
            double parsed = Double.parseDouble(values.get(1).toString());
            return Double.isFinite(parsed) ? parsed : null;
        } catch (Exception ex) {
            return null;
        }
    }
}
