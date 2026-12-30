package com.aiops.backend.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.util.Map;

@Service
public class PrometheusService {

    private static final int CONNECT_TIMEOUT_MS = 3000;
    private static final int READ_TIMEOUT_MS = 5000;

    private final String prometheusUrl;
    private final RestTemplate restTemplate;

    public PrometheusService(
            @Value("${aiops.prometheus.url:http://localhost:9090/api/v1/query}")
            String prometheusUrl) {

        this.prometheusUrl = prometheusUrl;

        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(CONNECT_TIMEOUT_MS);
        requestFactory.setReadTimeout(READ_TIMEOUT_MS);
        this.restTemplate = new RestTemplate(requestFactory);
    }

    public Map getMetric(String query) {

        URI uri = UriComponentsBuilder
                .fromUriString(prometheusUrl)
                .queryParam("query", "{query}")
                .encode()
                .buildAndExpand(query)
                .toUri();

        return restTemplate.getForObject(uri, Map.class);
    }

    public Map getBackendStatus() {
        return getMetric("up{job=\"aiops-backend\"}");
    }

    public Map getCpuUsage() {
        return getMetric("process_cpu_usage");
    }

    public Map getMemoryUsage() {
        return getMetric("jvm_memory_used_bytes");
    }

    public Map getCpuUsagePercent() {
        return getMetric("process_cpu_usage * 100");
    }

    public Map getHeapMemoryUsagePercent() {
        return getMetric(
                "100 * sum(jvm_memory_used_bytes{area=\"heap\"}) " +
                        "/ sum(jvm_memory_max_bytes{area=\"heap\"})"
        );
    }

    public Map getOdooProbeSuccess() {
        return getMetric("probe_success{job=\"odoo-health\"}");
    }

    public Map getOdooProbeDuration() {
        return getMetric("probe_duration_seconds{job=\"odoo-health\"}");
    }

    public Map getPostgresUp() {
        return getMetric("pg_up{job=\"postgresql-test\"}");
    }

    public Map getPostgresActiveConnections() {
        return getMetric("sum(pg_stat_activity_count{job=\"postgresql-test\"})");
    }

    public Map getPostgresMaxConnections() {
        return getMetric("max(pg_settings_max_connections{job=\"postgresql-test\"})");
    }

    public Map getPostgresConnectionUsagePercent() {
        return getMetric(
                "100 * sum(pg_stat_activity_count{job=\"postgresql-test\"}) "
                        + "/ max(pg_settings_max_connections{job=\"postgresql-test\"})"
        );
    }

    // Métriques ressources système (Actuator + cAdvisor réellement collectées)
    public Map getSystemCpuUsagePercent() {
        return getMetric("system_cpu_usage{job=\"aiops-backend\"} * 100");
    }

    public Map getDockerHostCpuUsagePercent() {
        return getMetric(
                "100 * sum(rate(container_cpu_usage_seconds_total{job=\"cadvisor\",id=\"/\"}[2m])) "
                        + "/ sum(machine_cpu_cores{job=\"cadvisor\"})"
        );
    }

    public Map getHostMemoryUsagePercent() {
        return getMetric(
                "100 * sum(container_memory_working_set_bytes{job=\"cadvisor\",id=\"/\"}) "
                        + "/ sum(machine_memory_bytes{job=\"cadvisor\"})"
        );
    }

    public Map getDiskFreePercent() {
        return getMetric(
                "100 * disk_free_bytes{job=\"aiops-backend\"} "
                        + "/ disk_total_bytes{job=\"aiops-backend\"}"
        );
    }

    // Métriques HTTP du backend Spring Boot (hors endpoints /actuator/*)
    public Map getBackendAvgResponseTimeMs() {
        return getMetric(
                "1000 * sum(rate(http_server_requests_seconds_sum{job=\"aiops-backend\",uri!~\"/actuator.*\"}[5m])) "
                        + "/ sum(rate(http_server_requests_seconds_count{job=\"aiops-backend\",uri!~\"/actuator.*\"}[5m]))"
        );
    }

    public Map getBackendHttpRequestCount5m() {
        return getMetric(
                "sum(increase(http_server_requests_seconds_count{job=\"aiops-backend\",uri!~\"/actuator.*\"}[5m]))"
        );
    }

    public Map getBackendHttp5xxRatePercent() {
        return getMetric(
                "100 * (sum(rate(http_server_requests_seconds_count{job=\"aiops-backend\",status=~\"5..\",uri!~\"/actuator.*\"}[5m])) or vector(0)) "
                        + "/ sum(rate(http_server_requests_seconds_count{job=\"aiops-backend\",uri!~\"/actuator.*\"}[5m]))"
        );
    }

    // Métriques du pool JDBC HikariCP (backend -> PostgreSQL)
    public Map getDbPoolPendingConnections() {
        return getMetric("sum(hikaricp_connections_pending{job=\"aiops-backend\"})");
    }

    public Map getDbPoolUsagePercent() {
        return getMetric(
                "100 * sum(hikaricp_connections_active{job=\"aiops-backend\"}) "
                        + "/ sum(hikaricp_connections_max{job=\"aiops-backend\"})"
        );
    }
}
