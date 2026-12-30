package com.aiops.backend.controller;

import com.aiops.backend.service.OdooHealthService;
import com.aiops.backend.service.PostgresHealthService;
import com.aiops.backend.service.PrometheusService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/monitoring")
public class MonitoringController {

    private final PrometheusService prometheusService;
    private final OdooHealthService odooHealthService;
    private final PostgresHealthService postgresHealthService;

    public MonitoringController(
            PrometheusService prometheusService,
            OdooHealthService odooHealthService,
            PostgresHealthService postgresHealthService) {

        this.prometheusService = prometheusService;
        this.odooHealthService = odooHealthService;
        this.postgresHealthService = postgresHealthService;
    }

    @GetMapping("/backend")
    public Map getBackendStatus() {
        return prometheusService.getBackendStatus();
    }

    @GetMapping("/cpu")
    public Map getCpuUsage() {
        return prometheusService.getCpuUsage();
    }

    @GetMapping("/memory")
    public Map getMemoryUsage() {
        return prometheusService.getMemoryUsage();
    }

    // État applicatif temps réel d'Odoo 17 (environnement de test port 8070)
    @GetMapping("/odoo")
    public OdooHealthService.OdooHealthStatus getOdooStatus() {
        return odooHealthService.checkHealth();
    }

    // État temps réel de PostgreSQL (JDBC + métriques postgres_exporter si actives)
    @GetMapping("/postgresql")
    public PostgresHealthService.PostgresHealthStatus getPostgresStatus() {
        return postgresHealthService.checkHealth();
    }

    // Vue consolidée des services supervisés pour l'espace Responsable IT
    @GetMapping("/overview")
    public Map<String, Object> getMonitoringOverview() {
        Map<String, Object> overview = new LinkedHashMap<>();
        overview.put("odoo", odooHealthService.checkHealth());
        overview.put("postgresql", postgresHealthService.checkHealth());
        try {
            overview.put("backend", prometheusService.getBackendStatus());
            overview.put("prometheusAvailable", true);
        } catch (Exception ex) {
            overview.put("backend", null);
            overview.put("prometheusAvailable", false);
        }
        return overview;
    }
}
