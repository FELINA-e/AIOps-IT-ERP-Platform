package com.aiops.backend.service;

import com.aiops.backend.entity.Incident;
import com.aiops.backend.entity.IncidentHistory;
import com.aiops.backend.entity.Technician;
import com.aiops.backend.enums.HistoryAction;
import com.aiops.backend.enums.IncidentSeverity;
import com.aiops.backend.enums.IncidentStatus;
import com.aiops.backend.repository.IncidentHistoryRepository;
import com.aiops.backend.repository.IncidentInterventionRepository;
import com.aiops.backend.repository.IncidentRepository;
import com.aiops.backend.repository.TechnicianRepository;
import com.aiops.backend.repository.UserAccountRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

// Vérifie que MonitoringScheduler ne résout jamais automatiquement un incident IN_PROGRESS
@SpringBootTest
@ActiveProfiles("test")
class MonitoringSchedulerProtectionTest {

    @MockitoBean
    private PrometheusService prometheusService;

    @Autowired
    private AnomalyDetectionService anomalyDetectionService;

    @Autowired
    private IncidentService incidentService;

    @Autowired
    private IncidentInterventionService incidentInterventionService;

    @Autowired
    private TechnicianService technicianService;

    @Autowired
    private IncidentRepository incidentRepository;

    @Autowired
    private IncidentHistoryRepository incidentHistoryRepository;

    @Autowired
    private IncidentInterventionRepository incidentInterventionRepository;

    @Autowired
    private TechnicianRepository technicianRepository;

    @Autowired
    private UserAccountRepository userAccountRepository;

    @Autowired
    private AuthService authService;

    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    @BeforeEach
    void resetIsolatedDatabase() {
        assertThat(datasourceUrl).startsWith("jdbc:h2:mem:");
        incidentInterventionRepository.deleteAll();
        incidentHistoryRepository.deleteAll();
        incidentRepository.deleteAll();
        userAccountRepository.deleteAll();
        technicianRepository.deleteAll();
        authService.seedDefaultUsers();
    }

    private Map<String, Object> prometheusMetric(String numericValue) {
        return Map.of(
                "status", "success",
                "data", Map.of(
                        "result", List.of(
                                Map.of("value", List.of(1700000000, numericValue))
                        )
                )
        );
    }

    @Test
    void schedulerNeverAutoResolvesInProgressIncidentButStillResolvesNewIncident() {
        Technician tech = technicianRepository.findByActiveTrueOrderByNameAsc().get(0);

        // Incident CPU pris en charge par un technicien (IN_PROGRESS)
        Incident cpuIncident = incidentService.createAutomaticIncident(
                "Utilisation CPU élevée", "Anomalie CPU", IncidentSeverity.HIGH, "CPU");
        incidentService.assignIncident(cpuIncident.getId(), tech.getId(), "Responsable IT", null);
        incidentInterventionService.takeIncidentInCharge(
                cpuIncident.getId(), tech.getId(), tech.getName(), "Prise en charge CPU");

        // Incident JVM Memory resté à NEW (non pris en charge)
        Incident memoryIncident = incidentService.createAutomaticIncident(
                "Utilisation mémoire élevée", "Anomalie JVM", IncidentSeverity.HIGH, "JVM Memory");

        // Prometheus retourne des métriques revenues à la normale
        when(prometheusService.getBackendStatus()).thenReturn(prometheusMetric("1"));
        when(prometheusService.getCpuUsagePercent()).thenReturn(prometheusMetric("25.0"));
        when(prometheusService.getHeapMemoryUsagePercent()).thenReturn(prometheusMetric("40.0"));

        // Exécution directe du scheduler de supervision
        MonitoringScheduler scheduler = new MonitoringScheduler(anomalyDetectionService);
        scheduler.monitorSystem();

        // L'incident IN_PROGRESS ne doit JAMAIS être résolu automatiquement
        Incident reloadedCpu = incidentRepository.findById(cpuIncident.getId()).orElseThrow();
        assertThat(reloadedCpu.getStatus()).isEqualTo(IncidentStatus.IN_PROGRESS);
        assertThat(reloadedCpu.getResolvedAt()).isNull();

        List<IncidentHistory> cpuHistory =
                incidentHistoryRepository.findByIncidentIdOrderByPerformedAtDescIdDesc(cpuIncident.getId());
        assertThat(cpuHistory)
                .noneMatch(entry -> entry.getAction() == HistoryAction.AUTO_RESOLVED);

        // L'incident NEW non pris en charge continue d'être résolu automatiquement par SYSTEM
        Incident reloadedMemory = incidentRepository.findById(memoryIncident.getId()).orElseThrow();
        assertThat(reloadedMemory.getStatus()).isEqualTo(IncidentStatus.RESOLVED);
        assertThat(reloadedMemory.getResolvedAt()).isNotNull();

        List<IncidentHistory> memoryHistory =
                incidentHistoryRepository.findByIncidentIdOrderByPerformedAtDescIdDesc(memoryIncident.getId());
        assertThat(memoryHistory.get(0).getAction()).isEqualTo(HistoryAction.AUTO_RESOLVED);
        assertThat(memoryHistory.get(0).getPerformedBy()).isEqualTo("SYSTEM");
    }

    @Test
    void schedulerDoesNotDuplicateInProgressIncidentWhenAnomalyPersists() {
        Technician tech = technicianRepository.findByActiveTrueOrderByNameAsc().get(0);

        Incident cpuIncident = incidentService.createAutomaticIncident(
                "Utilisation CPU élevée", "Anomalie CPU", IncidentSeverity.HIGH, "CPU");
        incidentService.assignIncident(cpuIncident.getId(), tech.getId(), "Responsable IT", null);
        incidentInterventionService.takeIncidentInCharge(
                cpuIncident.getId(), tech.getId(), tech.getName(), null);

        // L'anomalie CPU persiste (92 %)
        when(prometheusService.getBackendStatus()).thenReturn(prometheusMetric("1"));
        when(prometheusService.getCpuUsagePercent()).thenReturn(prometheusMetric("92.0"));
        when(prometheusService.getHeapMemoryUsagePercent()).thenReturn(prometheusMetric("35.0"));

        MonitoringScheduler scheduler = new MonitoringScheduler(anomalyDetectionService);
        scheduler.monitorSystem();

        // Aucun doublon créé et l'incident reste IN_PROGRESS
        assertThat(incidentRepository.count()).isEqualTo(1);
        Incident reloadedCpu = incidentRepository.findById(cpuIncident.getId()).orElseThrow();
        assertThat(reloadedCpu.getStatus()).isEqualTo(IncidentStatus.IN_PROGRESS);
    }
}
