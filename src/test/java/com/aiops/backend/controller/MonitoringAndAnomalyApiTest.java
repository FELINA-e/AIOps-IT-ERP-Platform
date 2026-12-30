package com.aiops.backend.controller;

import com.aiops.backend.entity.Incident;
import com.aiops.backend.enums.IncidentSeverity;
import com.aiops.backend.enums.IncidentStatus;
import com.aiops.backend.repository.IncidentHistoryRepository;
import com.aiops.backend.repository.IncidentInterventionRepository;
import com.aiops.backend.repository.IncidentRepository;
import com.aiops.backend.security.AuthTestSupport;
import com.aiops.backend.service.IncidentService;
import com.aiops.backend.service.PrometheusService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.client.ResourceAccessException;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

// Tests fonctionnels des endpoints de supervision (/api/monitoring/*, /api/anomalies/detect, /actuator/health)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class MonitoringAndAnomalyApiTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private PrometheusService prometheusService;

    @Autowired
    private IncidentService incidentService;

    @Autowired
    private IncidentRepository incidentRepository;

    @Autowired
    private IncidentHistoryRepository incidentHistoryRepository;

    @Autowired
    private IncidentInterventionRepository incidentInterventionRepository;

    @Autowired
    private AuthTestSupport auth;

    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    @BeforeEach
    void cleanIsolatedDatabase() {
        assertThat(datasourceUrl).startsWith("jdbc:h2:mem:");
        incidentInterventionRepository.deleteAll();
        incidentHistoryRepository.deleteAll();
        incidentRepository.deleteAll();
    }

    private Map<String, Object> prometheusMetric(String value) {
        return Map.of(
                "status", "success",
                "data", Map.of(
                        "result", List.of(
                                Map.of("value", List.of(1700000000, value))
                        )
                )
        );
    }

    @Test
    void monitoringEndpointsReturnPrometheusPayloadsWhenAvailable() throws Exception {
        when(prometheusService.getBackendStatus()).thenReturn(prometheusMetric("1"));
        when(prometheusService.getCpuUsage()).thenReturn(prometheusMetric("0.24"));
        when(prometheusService.getMemoryUsage()).thenReturn(prometheusMetric("256000000"));

        mockMvc.perform(get("/api/monitoring/backend").with(auth.asManager()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"));

        mockMvc.perform(get("/api/monitoring/cpu").with(auth.asManager()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"));

        mockMvc.perform(get("/api/monitoring/memory").with(auth.asManager()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"));
    }

    @Test
    void monitoringEndpointsReturn503JsonWhenPrometheusIsUnreachable() throws Exception {
        when(prometheusService.getBackendStatus())
                .thenThrow(new ResourceAccessException("Connection refused"));

        mockMvc.perform(get("/api/monitoring/backend").with(auth.asManager()))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.error").value("Service Unavailable"))
                .andExpect(jsonPath("$.path").value("/api/monitoring/backend"));
    }

    @Test
    void detectAnomaliesCreatesIncidentAndIgnoresNanMetricsWithoutFalseResolution() throws Exception {
        // Incident mémoire actif au statut NEW
        Incident memIncident = incidentService.createAutomaticIncident(
                "Utilisation mémoire élevée", "Anomalie JVM", IncidentSeverity.HIGH, "JVM Memory");

        // CPU en anomalie (91%), mémoire retournée en "NaN" par Prometheus
        when(prometheusService.getBackendStatus()).thenReturn(prometheusMetric("1"));
        when(prometheusService.getCpuUsagePercent()).thenReturn(prometheusMetric("91.5"));
        when(prometheusService.getHeapMemoryUsagePercent()).thenReturn(prometheusMetric("NaN"));

        mockMvc.perform(get("/api/anomalies/detect").with(auth.asManager()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].code").value("HIGH_CPU"))
                .andExpect(jsonPath("$[0].severity").value("HIGH"))
                .andExpect(jsonPath("$[0].detected").value(true));

        // L'incident mémoire ne doit PAS être résolu automatiquement sur une valeur NaN
        Incident reloadedMem = incidentRepository.findById(memIncident.getId()).orElseThrow();
        assertThat(reloadedMem.getStatus()).isEqualTo(IncidentStatus.NEW);

        // Un incident CPU a été créé automatiquement
        assertThat(incidentRepository.count()).isEqualTo(2);
    }

    @Test
    void actuatorHealthAllowsCorsFromFrontendOrigin() throws Exception {
        mockMvc.perform(options("/actuator/health")
                        .header(HttpHeaders.ORIGIN, "http://localhost:5173")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET"))
                .andExpect(status().isOk())
                .andExpect(header().string(
                        HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:5173"));
    }
}
