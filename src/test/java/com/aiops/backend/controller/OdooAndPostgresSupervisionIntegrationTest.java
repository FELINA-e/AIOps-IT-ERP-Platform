package com.aiops.backend.controller;

import com.aiops.backend.entity.Incident;
import com.aiops.backend.entity.Technician;
import com.aiops.backend.enums.HistoryAction;
import com.aiops.backend.enums.IncidentSeverity;
import com.aiops.backend.enums.IncidentStatus;
import com.aiops.backend.repository.IncidentHistoryRepository;
import com.aiops.backend.repository.IncidentInterventionRepository;
import com.aiops.backend.repository.IncidentRepository;
import com.aiops.backend.repository.TechnicianRepository;
import com.aiops.backend.repository.UserAccountRepository;
import com.aiops.backend.security.AuthTestSupport;
import com.aiops.backend.service.AnomalyDetectionService;
import com.aiops.backend.service.AuthService;
import com.aiops.backend.service.IncidentInterventionService;
import com.aiops.backend.service.IncidentService;
import com.aiops.backend.service.OdooHealthService;
import com.aiops.backend.service.PostgresHealthService;
import com.aiops.backend.service.PrometheusService;
import com.aiops.backend.service.TechnicianService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

// Tests d'intégration des Objectifs B, C et D : supervision Odoo 17 + PostgreSQL,
// détection AIOps, anti-doublon, auto-résolution, protection IN_PROGRESS et limite base partagée.
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class OdooAndPostgresSupervisionIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AnomalyDetectionService anomalyDetectionService;

    @Autowired
    private IncidentService incidentService;

    @Autowired
    private IncidentInterventionService incidentInterventionService;

    @Autowired
    private TechnicianService technicianService;

    @Autowired
    private AuthService authService;

    @Autowired
    private AuthTestSupport auth;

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

    @MockitoBean
    private PrometheusService prometheusService;

    @MockitoBean
    private OdooHealthService odooHealthService;

    @MockitoBean
    private PostgresHealthService postgresHealthService;

    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    @BeforeEach
    void resetDatabaseAndDefaultMocks() {
        assertThat(datasourceUrl).startsWith("jdbc:h2:mem:");
        incidentInterventionRepository.deleteAll();
        incidentHistoryRepository.deleteAll();
        incidentRepository.deleteAll();
        userAccountRepository.deleteAll();
        technicianRepository.deleteAll();
        technicianService.seedDefaultTechnicians();
        authService.seedDefaultUsers();

        // Métriques backend/CPU/JVM nominales par défaut
        when(prometheusService.getBackendStatus()).thenReturn(metricResponse("1"));
        when(prometheusService.getCpuUsagePercent()).thenReturn(metricResponse("12.5"));
        when(prometheusService.getHeapMemoryUsagePercent()).thenReturn(metricResponse("30.0"));

        when(odooHealthService.isEnabled()).thenReturn(true);
        when(odooHealthService.checkHealth()).thenReturn(odooUp());

        when(postgresHealthService.isEnabled()).thenReturn(true);
        when(postgresHealthService.checkHealth()).thenReturn(postgresUp());
    }

    private Map<String, Object> metricResponse(String value) {
        return Map.of(
                "status", "success",
                "data", Map.of(
                        "resultType", "vector",
                        "result", List.of(Map.of("value", List.of(1700000000, value)))
                )
        );
    }

    private OdooHealthService.OdooHealthStatus odooUp() {
        return new OdooHealthService.OdooHealthStatus(
                "Odoo 17",
                true,
                "UP",
                "http://localhost:8070/web/health",
                200,
                18L,
                "Odoo 17 opérationnel (HTTP 200 - pass)",
                LocalDateTime.now()
        );
    }

    private OdooHealthService.OdooHealthStatus odooDown() {
        return new OdooHealthService.OdooHealthStatus(
                "Odoo 17",
                false,
                "DOWN",
                "http://localhost:8070/web/health",
                null,
                3001L,
                "Odoo 17 inaccessible ou délai de réponse dépassé (http://localhost:8070/web/health)",
                LocalDateTime.now()
        );
    }

    private PostgresHealthService.PostgresHealthStatus postgresUp() {
        return new PostgresHealthService.PostgresHealthStatus(
                "PostgreSQL",
                true,
                "UP",
                "aiops_test",
                true,
                1.0,
                7.0,
                4L,
                "PostgreSQL opérationnel (base : aiops_test)",
                LocalDateTime.now()
        );
    }

    private PostgresHealthService.PostgresHealthStatus postgresDownSharedDb() {
        return new PostgresHealthService.PostgresHealthStatus(
                "PostgreSQL",
                false,
                "DOWN",
                null,
                false,
                0.0,
                null,
                3005L,
                "Base PostgreSQL inaccessible — Limite architecturale : base partagée hors ligne.",
                LocalDateTime.now()
        );
    }

    private PostgresHealthService.PostgresHealthStatus postgresDownExporterOnly() {
        return new PostgresHealthService.PostgresHealthStatus(
                "PostgreSQL",
                false,
                "DOWN",
                "aiops_test",
                true,
                0.0,
                0.0,
                5L,
                "postgres_exporter signale PostgreSQL indisponible (pg_up = 0)",
                LocalDateTime.now()
        );
    }

    @Test
    void monitoringEndpointsReturnOdooPostgresAndOverviewForManagerOnly() throws Exception {
        mockMvc.perform(get("/api/monitoring/odoo").with(auth.asManager()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.service").value("Odoo 17"))
                .andExpect(jsonPath("$.healthy").value(true))
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.httpStatus").value(200));

        mockMvc.perform(get("/api/monitoring/postgresql").with(auth.asManager()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.service").value("PostgreSQL"))
                .andExpect(jsonPath("$.healthy").value(true))
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.database").value("aiops_test"))
                .andExpect(jsonPath("$.persistenceAvailable").value(true))
                .andExpect(jsonPath("$.activeConnections").value(7.0));

        mockMvc.perform(get("/api/monitoring/overview").with(auth.asManager()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.odoo.status").value("UP"))
                .andExpect(jsonPath("$.postgresql.status").value("UP"))
                .andExpect(jsonPath("$.prometheusAvailable").value(true));

        // Accès interdit pour Consultant ERP et Technicien IT
        Technician tech = technicianRepository.findByActiveTrueOrderByNameAsc().get(0);
        mockMvc.perform(get("/api/monitoring/overview").with(auth.asConsultant()))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/monitoring/odoo").with(auth.asTechnician(tech)))
                .andExpect(status().isForbidden());
    }

    @Test
    void odooDownCreatesSingleCriticalIncidentAndAutoResolvesOnRecovery() {
        when(odooHealthService.checkHealth()).thenReturn(odooDown());

        // Premier cycle : détection + création automatique avec contexte ERP TRANSVERSAL + SYSTEM
        List<Map<String, Object>> firstCycle = anomalyDetectionService.detectAnomalies();
        assertThat(firstCycle).hasSize(1);
        assertThat(firstCycle.get(0).get("code")).isEqualTo("ODOO_UNAVAILABLE");
        assertThat(firstCycle.get(0).get("affectedService")).isEqualTo("Odoo 17");
        assertThat(firstCycle.get(0).get("persisted")).isEqualTo(true);

        // Deuxième cycle consécutif : anti-doublon garanti
        anomalyDetectionService.detectAnomalies();

        List<Incident> incidents = incidentRepository.findAll();
        assertThat(incidents).hasSize(1);
        Incident odooIncident = incidents.get(0);
        assertThat(odooIncident.getTitle()).isEqualTo("Odoo 17 indisponible");
        assertThat(odooIncident.getAffectedService()).isEqualTo("Odoo 17");
        assertThat(odooIncident.getSeverity()).isEqualTo(IncidentSeverity.CRITICAL);
        assertThat(odooIncident.getStatus()).isEqualTo(IncidentStatus.NEW);
        assertThat(odooIncident.getErpModule()).isEqualTo("TRANSVERSAL");
        assertThat(odooIncident.getBusinessProcess()).contains("Odoo 17");

        // Historique CREATED par SYSTEM
        var historyAfterCreate = incidentHistoryRepository
                .findByIncidentIdOrderByPerformedAtDescIdDesc(odooIncident.getId());
        assertThat(historyAfterCreate).hasSize(1);
        assertThat(historyAfterCreate.get(0).getAction()).isEqualTo(HistoryAction.CREATED);
        assertThat(historyAfterCreate.get(0).getPerformedBy()).isEqualTo("SYSTEM");

        // Rétablissement d'Odoo -> résolution automatique de l'incident NEW
        when(odooHealthService.checkHealth()).thenReturn(odooUp());
        List<Map<String, Object>> recoveryCycle = anomalyDetectionService.detectAnomalies();
        assertThat(recoveryCycle).isEmpty();

        Incident resolved = incidentRepository.findById(odooIncident.getId()).orElseThrow();
        assertThat(resolved.getStatus()).isEqualTo(IncidentStatus.RESOLVED);
        assertThat(resolved.getResolvedAt()).isNotNull();

        var historyAfterResolve = incidentHistoryRepository
                .findByIncidentIdOrderByPerformedAtDescIdDesc(odooIncident.getId());
        assertThat(historyAfterResolve).hasSize(2);
        assertThat(historyAfterResolve.get(0).getAction()).isEqualTo(HistoryAction.AUTO_RESOLVED);
        assertThat(historyAfterResolve.get(0).getPerformedBy()).isEqualTo("SYSTEM");
    }

    @Test
    void odooRecoveryNeverAutoResolvesIncidentTakenInChargeByTechnician() {
        when(odooHealthService.checkHealth()).thenReturn(odooDown());
        anomalyDetectionService.detectAnomalies();

        Incident odooIncident = incidentRepository.findAll().get(0);
        Technician tech = technicianRepository.findByActiveTrueOrderByNameAsc().get(0);
        incidentService.assignIncident(odooIncident.getId(), tech.getId(), "Amine El Fassi", null);
        incidentInterventionService.takeIncidentInCharge(
                odooIncident.getId(), tech.getId(), tech.getName(), "Diagnostic Odoo en cours");

        // Odoo revient UP, mais l'incident est IN_PROGRESS -> protégé contre l'auto-résolution
        when(odooHealthService.checkHealth()).thenReturn(odooUp());
        anomalyDetectionService.detectAnomalies();

        Incident reloaded = incidentRepository.findById(odooIncident.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(IncidentStatus.IN_PROGRESS);
        assertThat(reloaded.getResolvedAt()).isNull();
    }

    @Test
    void sharedPostgresOutageDoesNotClaimPersistenceAndRecordsHonestTraceOnRecovery() {
        when(postgresHealthService.checkHealth()).thenReturn(postgresDownSharedDb());

        // Pendant la coupure totale de la base partagée : persisted = false, aucun incident créé
        List<Map<String, Object>> duringOutage = anomalyDetectionService.detectAnomalies();
        assertThat(duringOutage).hasSize(1);
        assertThat(duringOutage.get(0).get("code")).isEqualTo("POSTGRES_UNAVAILABLE");
        assertThat(duringOutage.get(0).get("persisted")).isEqualTo(false);
        assertThat(incidentRepository.count()).isZero();

        // Au rétablissement de la base : l'épisode est tracé puis marqué AUTO_RESOLVED par SYSTEM
        when(postgresHealthService.checkHealth()).thenReturn(postgresUp());
        List<Map<String, Object>> afterRecovery = anomalyDetectionService.detectAnomalies();
        assertThat(afterRecovery).isEmpty();

        List<Incident> incidents = incidentRepository.findAll();
        assertThat(incidents).hasSize(1);
        Incident pgTrace = incidents.get(0);
        assertThat(pgTrace.getAffectedService()).isEqualTo("PostgreSQL");
        assertThat(pgTrace.getErpModule()).isEqualTo("TRANSVERSAL");
        assertThat(pgTrace.getStatus()).isEqualTo(IncidentStatus.RESOLVED);
        assertThat(pgTrace.getDescription()).contains("enregistrée au rétablissement");

        var history = incidentHistoryRepository.findByIncidentIdOrderByPerformedAtDescIdDesc(pgTrace.getId());
        assertThat(history).extracting(h -> h.getAction())
                .containsExactly(HistoryAction.AUTO_RESOLVED, HistoryAction.CREATED);
    }

    @Test
    void postgresExporterDownWhilePersistenceAvailableCreatesSingleIncidentAndAutoResolves() {
        when(postgresHealthService.checkHealth()).thenReturn(postgresDownExporterOnly());

        List<Map<String, Object>> first = anomalyDetectionService.detectAnomalies();
        assertThat(first).hasSize(1);
        assertThat(first.get(0).get("code")).isEqualTo("POSTGRES_UNAVAILABLE");
        assertThat(first.get(0).get("persisted")).isEqualTo(true);

        // Anti-doublon
        anomalyDetectionService.detectAnomalies();
        assertThat(incidentRepository.count()).isEqualTo(1L);
        Incident pgIncident = incidentRepository.findAll().get(0);
        assertThat(pgIncident.getStatus()).isEqualTo(IncidentStatus.NEW);
        assertThat(pgIncident.getSeverity()).isEqualTo(IncidentSeverity.CRITICAL);
        assertThat(pgIncident.getErpModule()).isEqualTo("TRANSVERSAL");

        // Retour à la normale -> auto-résolution
        when(postgresHealthService.checkHealth()).thenReturn(postgresUp());
        anomalyDetectionService.detectAnomalies();

        Incident resolved = incidentRepository.findById(pgIncident.getId()).orElseThrow();
        assertThat(resolved.getStatus()).isEqualTo(IncidentStatus.RESOLVED);
    }
}
