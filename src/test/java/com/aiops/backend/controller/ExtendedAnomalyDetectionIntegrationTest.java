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

// Suite complète de la Phase 11 : vérifie toutes les règles étendues, la persistance sur
// plusieurs vérifications consécutives (consecutive-checks=2), l'anti-doublon par (service, type),
// la non-collision multi-anomalies sur un même service, l'auto-résolution NEW, la protection IN_PROGRESS
// et la recréation après résolution.
@SpringBootTest(properties = {
        "aiops.anomaly.consecutive-checks=2"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ExtendedAnomalyDetectionIntegrationTest {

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
    void setupNominalMocksAndCleanDb() {
        assertThat(datasourceUrl).startsWith("jdbc:h2:mem:");
        anomalyDetectionService.resetDetectionState();
        incidentInterventionRepository.deleteAll();
        incidentHistoryRepository.deleteAll();
        incidentRepository.deleteAll();
        userAccountRepository.deleteAll();
        technicianRepository.deleteAll();
        technicianService.seedDefaultTechnicians();
        authService.seedDefaultUsers();

        // Toutes les métriques nominales par défaut
        when(prometheusService.getBackendStatus()).thenReturn(metric("1"));
        when(prometheusService.getCpuUsagePercent()).thenReturn(metric("15.0"));
        when(prometheusService.getSystemCpuUsagePercent()).thenReturn(metric("22.0"));
        when(prometheusService.getHeapMemoryUsagePercent()).thenReturn(metric("35.0"));
        when(prometheusService.getHostMemoryUsagePercent()).thenReturn(metric("40.0"));
        when(prometheusService.getDiskFreePercent()).thenReturn(metric("60.0"));
        when(prometheusService.getBackendAvgResponseTimeMs()).thenReturn(metric("120.0"));
        when(prometheusService.getBackendHttpRequestCount5m()).thenReturn(metric("50.0"));
        when(prometheusService.getBackendHttp5xxRatePercent()).thenReturn(metric("0.0"));
        when(prometheusService.getPostgresConnectionUsagePercent()).thenReturn(metric("15.0"));
        when(prometheusService.getPostgresActiveConnections()).thenReturn(metric("15.0"));
        when(prometheusService.getDbPoolPendingConnections()).thenReturn(metric("0.0"));
        when(prometheusService.getDbPoolUsagePercent()).thenReturn(metric("10.0"));

        when(odooHealthService.isEnabled()).thenReturn(true);
        when(odooHealthService.checkHealth()).thenReturn(odooUp(40L));

        when(postgresHealthService.isEnabled()).thenReturn(true);
        when(postgresHealthService.checkHealth()).thenReturn(postgresUp());
    }

    private Map<String, Object> metric(String value) {
        return Map.of(
                "status", "success",
                "data", Map.of(
                        "resultType", "vector",
                        "result", List.of(Map.of("value", List.of(1700000000, value)))
                )
        );
    }

    private OdooHealthService.OdooHealthStatus odooUp(long responseMs) {
        return new OdooHealthService.OdooHealthStatus(
                "Odoo 17", true, "UP", "http://localhost:8070/web/health",
                200, responseMs, "Odoo 17 opérationnel (HTTP 200 - pass)", LocalDateTime.now()
        );
    }

    private OdooHealthService.OdooHealthStatus odooDown() {
        return new OdooHealthService.OdooHealthStatus(
                "Odoo 17", false, "DOWN", "http://localhost:8070/web/health",
                null, 3005L, "Odoo 17 inaccessible", LocalDateTime.now()
        );
    }

    private PostgresHealthService.PostgresHealthStatus postgresUp() {
        return new PostgresHealthService.PostgresHealthStatus(
                "PostgreSQL", true, "UP", "aiops_test", true,
                1.0, 15.0, 4L, "PostgreSQL opérationnel", LocalDateTime.now()
        );
    }

    private PostgresHealthService.PostgresHealthStatus postgresDownSharedDb() {
        return new PostgresHealthService.PostgresHealthStatus(
                "PostgreSQL", false, "DOWN", null, false,
                0.0, null, 3001L, "Base PostgreSQL inaccessible", LocalDateTime.now()
        );
    }

    // ---------- 1 & 2. CPU élevé (persistance requise) & CPU normal ----------

    @Test
    void systemCpuAboveThresholdCreatesIncidentOnlyAfterConsecutiveChecksAndNormalCpuCreatesNothing() {
        // CPU normal -> aucune création
        assertThat(anomalyDetectionService.detectAnomalies()).isEmpty();
        assertThat(anomalyDetectionService.detectAnomalies()).isEmpty();
        assertThat(incidentRepository.count()).isZero();

        // Pic transitoire isolé (1 seule vérification > 85 %) puis retour à la normale -> aucun faux positif
        when(prometheusService.getSystemCpuUsagePercent()).thenReturn(metric("89.0"));
        assertThat(anomalyDetectionService.detectAnomalies()).isEmpty();
        assertThat(incidentRepository.count()).isZero();

        when(prometheusService.getSystemCpuUsagePercent()).thenReturn(metric("30.0"));
        assertThat(anomalyDetectionService.detectAnomalies()).isEmpty();
        assertThat(incidentRepository.count()).isZero();

        // Anomalie persistante : 2 vérifications consécutives >= 85 % -> création CPU_HIGH
        when(prometheusService.getSystemCpuUsagePercent()).thenReturn(metric("88.5"));
        assertThat(anomalyDetectionService.detectAnomalies()).isEmpty(); // 1/2
        List<Map<String, Object>> confirmed = anomalyDetectionService.detectAnomalies(); // 2/2

        assertThat(confirmed).hasSize(1);
        assertThat(confirmed.get(0).get("code")).isEqualTo("CPU_HIGH");
        assertThat(confirmed.get(0).get("severity")).isEqualTo("HIGH");

        List<Incident> incidents = incidentRepository.findAll();
        assertThat(incidents).hasSize(1);
        assertThat(incidents.get(0).getAnomalyType()).isEqualTo("CPU_HIGH");
        assertThat(incidents.get(0).getAffectedService()).isEqualTo("System CPU");
        assertThat(incidents.get(0).getErpModule()).isEqualTo("TRANSVERSAL");
        assertThat(incidents.get(0).getStatus()).isEqualTo(IncidentStatus.NEW);

        // 3e vérification toujours haute -> aucun doublon
        anomalyDetectionService.detectAnomalies();
        assertThat(incidentRepository.count()).isEqualTo(1L);
    }

    // ---------- 3. Mémoire RAM hôte (cAdvisor) au-dessus du seuil ----------

    @Test
    void hostMemoryAboveThresholdCreatesMemoryHighDistinctFromJvmHeap() {
        when(prometheusService.getHostMemoryUsagePercent()).thenReturn(metric("92.4"));

        assertThat(anomalyDetectionService.detectAnomalies()).isEmpty(); // 1/2
        List<Map<String, Object>> detected = anomalyDetectionService.detectAnomalies(); // 2/2

        assertThat(detected).hasSize(1);
        assertThat(detected.get(0).get("code")).isEqualTo("MEMORY_HIGH");
        assertThat(detected.get(0).get("affectedService")).isEqualTo("System Memory");

        Incident incident = incidentRepository.findAll().get(0);
        assertThat(incident.getAnomalyType()).isEqualTo("MEMORY_HIGH");
        assertThat(incident.getSeverity()).isEqualTo(IncidentSeverity.HIGH);
        assertThat(incident.getErpModule()).isEqualTo("TRANSVERSAL");
    }

    // ---------- 4. Espace disque sous le seuil ----------

    @Test
    void lowDiskSpaceCreatesCriticalDiskLowIncidentAndAutoResolvesWhenFreed() {
        when(prometheusService.getDiskFreePercent()).thenReturn(metric("4.2"));

        anomalyDetectionService.detectAnomalies(); // 1/2
        List<Map<String, Object>> detected = anomalyDetectionService.detectAnomalies(); // 2/2

        assertThat(detected).hasSize(1);
        assertThat(detected.get(0).get("code")).isEqualTo("DISK_LOW");
        assertThat(detected.get(0).get("severity")).isEqualTo("CRITICAL");

        Incident incident = incidentRepository.findAll().get(0);
        assertThat(incident.getAffectedService()).isEqualTo("Disk Space");
        assertThat(incident.getAnomalyType()).isEqualTo("DISK_LOW");
        assertThat(incident.getErpModule()).isEqualTo("TRANSVERSAL");

        // Retour à la normale (espace disque libéré à 45 %) -> résolution automatique
        when(prometheusService.getDiskFreePercent()).thenReturn(metric("45.0"));
        anomalyDetectionService.detectAnomalies();

        Incident resolved = incidentRepository.findById(incident.getId()).orElseThrow();
        assertThat(resolved.getStatus()).isEqualTo(IncidentStatus.RESOLVED);
        assertThat(resolved.getResolvedAt()).isNotNull();
    }

    // ---------- 5 & 6. Backend indisponible, temps de réponse élevé & taux HTTP 5xx ----------

    @Test
    void backendUnavailableSlowResponseAndHigh5xxRateCoexistWithoutCollision() {
        // 1 requête isolée avec 100 % d'erreurs 5xx (< minRequests=5) ne doit PAS déclencher d'incident
        when(prometheusService.getBackendHttpRequestCount5m()).thenReturn(metric("1.0"));
        when(prometheusService.getBackendHttp5xxRatePercent()).thenReturn(metric("100.0"));
        anomalyDetectionService.detectAnomalies();
        anomalyDetectionService.detectAnomalies();
        assertThat(incidentRepository.count()).isZero();

        // Trafic suffisant (20 requêtes) avec 12 % d'erreurs 5xx + latence 2100 ms + up=0
        when(prometheusService.getBackendStatus()).thenReturn(metric("0"));
        when(prometheusService.getBackendAvgResponseTimeMs()).thenReturn(metric("2100.0"));
        when(prometheusService.getBackendHttpRequestCount5m()).thenReturn(metric("20.0"));
        when(prometheusService.getBackendHttp5xxRatePercent()).thenReturn(metric("12.0"));

        anomalyDetectionService.detectAnomalies(); // 1/2
        List<Map<String, Object>> detected = anomalyDetectionService.detectAnomalies(); // 2/2

        assertThat(detected).extracting(m -> m.get("code"))
                .containsExactlyInAnyOrder("BACKEND_UNAVAILABLE", "HIGH_RESPONSE_TIME", "HIGH_HTTP_ERROR_RATE");
        assertThat(incidentRepository.count()).isEqualTo(3L);

        // Si le backend revient UP (up=1) mais reste lent, seul BACKEND_UNAVAILABLE est auto-résolu !
        when(prometheusService.getBackendStatus()).thenReturn(metric("1"));
        anomalyDetectionService.detectAnomalies();

        List<Incident> all = incidentRepository.findAll();
        assertThat(all).filteredOn(i -> "BACKEND_UNAVAILABLE".equals(i.getAnomalyType()))
                .singleElement().extracting(Incident::getStatus).isEqualTo(IncidentStatus.RESOLVED);
        assertThat(all).filteredOn(i -> "HIGH_RESPONSE_TIME".equals(i.getAnomalyType()))
                .singleElement().extracting(Incident::getStatus).isEqualTo(IncidentStatus.NEW);
        assertThat(all).filteredOn(i -> "HIGH_HTTP_ERROR_RATE".equals(i.getAnomalyType()))
                .singleElement().extracting(Incident::getStatus).isEqualTo(IncidentStatus.NEW);
    }

    // ---------- 7 & 8. PostgreSQL indisponible (base partagée) & connexions élevées / pool saturé ----------

    @Test
    void postgresConnectionsAndPoolSaturationAreTrackedIndependentlyFromPostgresUp() {
        // Connexions à 86 % + 2 requêtes en attente dans HikariCP alors que pg_up = 1
        when(prometheusService.getPostgresConnectionUsagePercent()).thenReturn(metric("86.0"));
        when(prometheusService.getPostgresActiveConnections()).thenReturn(metric("86.0"));
        when(prometheusService.getDbPoolPendingConnections()).thenReturn(metric("2.0"));

        anomalyDetectionService.detectAnomalies(); // 1/2
        List<Map<String, Object>> detected = anomalyDetectionService.detectAnomalies(); // 2/2

        assertThat(detected).extracting(m -> m.get("code"))
                .containsExactlyInAnyOrder("DB_CONNECTIONS_HIGH", "DB_POOL_SATURATED");
        assertThat(incidentRepository.count()).isEqualTo(2L);

        // Vérification critique : au cycle suivant, PostgreSQL est toujours UP (pg_up=1),
        // mais DB_CONNECTIONS_HIGH ne doit PAS être faussement résolu !
        anomalyDetectionService.detectAnomalies();
        assertThat(incidentRepository.findAll())
                .allMatch(i -> i.getStatus() == IncidentStatus.NEW);

        // Retour à la normale des connexions -> auto-résolution ciblée
        when(prometheusService.getPostgresConnectionUsagePercent()).thenReturn(metric("20.0"));
        when(prometheusService.getPostgresActiveConnections()).thenReturn(metric("20.0"));
        when(prometheusService.getDbPoolPendingConnections()).thenReturn(metric("0.0"));
        anomalyDetectionService.detectAnomalies();

        assertThat(incidentRepository.findAll())
                .allMatch(i -> i.getStatus() == IncidentStatus.RESOLVED);
    }

    @Test
    void sharedPostgresOutagePreservesHonestNonPersistenceAndTracesOnRecovery() {
        when(postgresHealthService.checkHealth()).thenReturn(postgresDownSharedDb());

        anomalyDetectionService.detectAnomalies(); // 1/2
        List<Map<String, Object>> outage = anomalyDetectionService.detectAnomalies(); // 2/2

        assertThat(outage).hasSize(1);
        assertThat(outage.get(0).get("code")).isEqualTo("POSTGRES_UNAVAILABLE");
        assertThat(outage.get(0).get("persisted")).isEqualTo(false);
        assertThat(incidentRepository.count()).isZero();

        // Retour de PostgreSQL -> trace honnête + auto-résolution
        when(postgresHealthService.checkHealth()).thenReturn(postgresUp());
        anomalyDetectionService.detectAnomalies();

        List<Incident> incidents = incidentRepository.findAll();
        assertThat(incidents).hasSize(1);
        assertThat(incidents.get(0).getAnomalyType()).isEqualTo("POSTGRES_UNAVAILABLE");
        assertThat(incidents.get(0).getStatus()).isEqualTo(IncidentStatus.RESOLVED);
    }

    // ---------- 9 & 10. Odoo indisponible & Odoo lent ----------

    @Test
    void odooSlowAndOdooUnavailableAreDetectedAndResolvedIndependently() {
        // Odoo joignable mais lent (2600 ms >= 2000 ms)
        when(odooHealthService.checkHealth()).thenReturn(odooUp(2600L));

        anomalyDetectionService.detectAnomalies(); // 1/2
        List<Map<String, Object>> slow = anomalyDetectionService.detectAnomalies(); // 2/2

        assertThat(slow).hasSize(1);
        assertThat(slow.get(0).get("code")).isEqualTo("ODOO_SLOW");
        assertThat(slow.get(0).get("affectedService")).isEqualTo("Odoo 17");
        assertThat(incidentRepository.count()).isEqualTo(1L);

        // Odoo tombe ensuite totalement en panne -> création ODOO_UNAVAILABLE sans doublonner ni fermer ODOO_SLOW
        when(odooHealthService.checkHealth()).thenReturn(odooDown());
        anomalyDetectionService.detectAnomalies(); // 1/2
        List<Map<String, Object>> down = anomalyDetectionService.detectAnomalies(); // 2/2

        assertThat(down).hasSize(1);
        assertThat(down.get(0).get("code")).isEqualTo("ODOO_UNAVAILABLE");
        assertThat(incidentRepository.count()).isEqualTo(2L);

        // Retour d'Odoo sain et rapide (50 ms) -> résolution des deux incidents NEW
        when(odooHealthService.checkHealth()).thenReturn(odooUp(50L));
        anomalyDetectionService.detectAnomalies();

        assertThat(incidentRepository.findAll())
                .allMatch(i -> i.getStatus() == IncidentStatus.RESOLVED);
    }

    // ---------- 12, 13 & 14. Protection IN_PROGRESS + recréation d'un nouvel incident après résolution ----------

    @Test
    void inProgressIncidentIsNeverAutoResolvedOrOverwrittenAndNewOutageAfterResolutionCreatesNewIncident() {
        Technician tech = technicianRepository.findByActiveTrueOrderByNameAsc().get(0);

        // Déclenchement d'une anomalie ODOO_SLOW
        when(odooHealthService.checkHealth()).thenReturn(odooUp(2500L));
        anomalyDetectionService.detectAnomalies();
        anomalyDetectionService.detectAnomalies();

        Incident firstIncident = incidentRepository.findAll().get(0);
        incidentService.assignIncident(firstIncident.getId(), tech.getId(), "Amine El Fassi", null);
        incidentInterventionService.takeIncidentInCharge(
                firstIncident.getId(), tech.getId(), tech.getName(), "Analyse lenteur Odoo");
        incidentInterventionService.addIntervention(
                firstIncident.getId(), tech.getId(),
                "Requête SQL lente sur stock_move",
                "Analyse plan d'exécution",
                "Optimisation en cours",
                tech.getName()
        );

        // Retour à la normale : l'incident IN_PROGRESS ne doit PAS être résolu ni écrasé
        when(odooHealthService.checkHealth()).thenReturn(odooUp(45L));
        anomalyDetectionService.detectAnomalies();

        Incident protectedInc = incidentRepository.findById(firstIncident.getId()).orElseThrow();
        assertThat(protectedInc.getStatus()).isEqualTo(IncidentStatus.IN_PROGRESS);
        assertThat(protectedInc.getDiagnosis()).isEqualTo("Requête SQL lente sur stock_move");
        assertThat(protectedInc.getResolutionReport()).isEqualTo("Optimisation en cours");

        // Le technicien résout l'incident
        incidentInterventionService.resolveIncident(
                firstIncident.getId(), tech.getId(), null, null, "Index ajouté et validé", tech.getName());

        // Nouvelle anomalie ODOO_SLOW après résolution -> un SECOND incident distinct peut être créé
        when(odooHealthService.checkHealth()).thenReturn(odooUp(3100L));
        anomalyDetectionService.detectAnomalies(); // 1/2
        anomalyDetectionService.detectAnomalies(); // 2/2

        List<Incident> all = incidentRepository.findAll();
        assertThat(all).hasSize(2);
        assertThat(all).filteredOn(i -> i.getStatus() == IncidentStatus.NEW).hasSize(1);
        assertThat(all).filteredOn(i -> i.getStatus() == IncidentStatus.RESOLVED).hasSize(1);

        // Vérifier que l'historique contient CREATED par SYSTEM sur le nouvel incident
        Incident secondIncident = all.stream()
                .filter(i -> i.getStatus() == IncidentStatus.NEW)
                .findFirst().orElseThrow();
        assertThat(incidentHistoryRepository.findByIncidentIdOrderByPerformedAtDescIdDesc(secondIncident.getId()))
                .singleElement()
                .satisfies(h -> {
                    assertThat(h.getAction()).isEqualTo(HistoryAction.CREATED);
                    assertThat(h.getPerformedBy()).isEqualTo("SYSTEM");
                });
    }

    // ---------- Endpoint /api/anomalies/rules protégé RBAC ----------

    @Test
    void anomalyRulesEndpointExposesConfiguredThresholdsForManagerOnly() throws Exception {
        Technician tech = technicianRepository.findByActiveTrueOrderByNameAsc().get(0);

        mockMvc.perform(get("/api/anomalies/rules").with(auth.asManager()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.consecutiveChecksRequired").value(2))
                .andExpect(jsonPath("$.thresholds.systemCpuThresholdPercent").value(85.0))
                .andExpect(jsonPath("$.thresholds.systemMemoryThresholdPercent").value(90.0))
                .andExpect(jsonPath("$.thresholds.diskFreeMinPercent").value(10.0))
                .andExpect(jsonPath("$.thresholds.postgresConnectionsThresholdPercent").value(80.0))
                .andExpect(jsonPath("$.thresholds.odooResponseTimeMs").value(2000));

        // RBAC inchangé : refusé aux autres rôles et non authentifiés
        mockMvc.perform(get("/api/anomalies/rules")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/anomalies/rules").with(auth.asConsultant())).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/anomalies/rules").with(auth.asTechnician(tech))).andExpect(status().isForbidden());
    }
}
