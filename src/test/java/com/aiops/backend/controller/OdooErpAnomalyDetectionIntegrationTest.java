package com.aiops.backend.controller;

import com.aiops.backend.entity.Incident;
import com.aiops.backend.entity.IncidentHistory;
import com.aiops.backend.entity.Technician;
import com.aiops.backend.enums.HistoryAction;
import com.aiops.backend.enums.IncidentPriority;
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
import com.aiops.backend.service.OdooErpClientService;
import com.aiops.backend.service.OdooErpClientService.OdooErpAccessException;
import com.aiops.backend.service.OdooErpClientService.OrderpointSnapshot;
import com.aiops.backend.service.OdooErpClientService.PickingSnapshot;
import com.aiops.backend.service.OdooErpClientService.SalesOrderSnapshot;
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
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Suite complète d'intégration (base H2 isolée, consecutive-checks=2, seuil SD critique=48h) couvrant :
// - 8.1 Règle MM STOCK_CRITICALLY_LOW (11 scénarios)
// - 8.2 Règle SD SALES_ORDER_DELAYED (10 scénarios)
// - 8.3 Résilience (Odoo DOWN, auth, JSON-RPC, réponse invalide, timeout, données incomplètes, isolation MM/SD)
// - Compatibilité JSON (anomalyKey masqué) et endpoint /api/anomalies/rules.
@SpringBootTest(properties = {
        "aiops.anomaly.consecutive-checks=2",
        "aiops.anomaly.odoo-sales-delay-grace-minutes=0",
        "aiops.anomaly.odoo-sales-critical-delay-hours=48"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class OdooErpAnomalyDetectionIntegrationTest {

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
    private OdooErpClientService odooErpClientService;

    @MockitoBean
    private PostgresHealthService postgresHealthService;

    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    @BeforeEach
    void setupNominalState() {
        assertThat(datasourceUrl).startsWith("jdbc:h2:mem:");
        anomalyDetectionService.resetDetectionState();
        incidentInterventionRepository.deleteAll();
        incidentHistoryRepository.deleteAll();
        incidentRepository.deleteAll();
        userAccountRepository.deleteAll();
        technicianRepository.deleteAll();
        technicianService.seedDefaultTechnicians();
        authService.seedDefaultUsers();

        // Métriques système / backend / PG nominales
        when(prometheusService.getBackendStatus()).thenReturn(metric("1"));
        when(prometheusService.getCpuUsagePercent()).thenReturn(metric("10.0"));
        when(prometheusService.getSystemCpuUsagePercent()).thenReturn(metric("15.0"));
        when(prometheusService.getHeapMemoryUsagePercent()).thenReturn(metric("30.0"));
        when(prometheusService.getHostMemoryUsagePercent()).thenReturn(metric("35.0"));
        when(prometheusService.getDiskFreePercent()).thenReturn(metric("70.0"));
        when(prometheusService.getBackendAvgResponseTimeMs()).thenReturn(metric("80.0"));
        when(prometheusService.getBackendHttpRequestCount5m()).thenReturn(metric("40.0"));
        when(prometheusService.getBackendHttp5xxRatePercent()).thenReturn(metric("0.0"));
        when(prometheusService.getPostgresConnectionUsagePercent()).thenReturn(metric("10.0"));
        when(prometheusService.getPostgresActiveConnections()).thenReturn(metric("10.0"));
        when(prometheusService.getDbPoolPendingConnections()).thenReturn(metric("0.0"));
        when(prometheusService.getDbPoolUsagePercent()).thenReturn(metric("10.0"));

        when(odooHealthService.isEnabled()).thenReturn(true);
        when(odooHealthService.checkHealth()).thenReturn(odooUp());

        when(postgresHealthService.isEnabled()).thenReturn(true);
        when(postgresHealthService.checkHealth()).thenReturn(postgresUp());

        when(odooErpClientService.isMmEnabled()).thenReturn(true);
        when(odooErpClientService.isSdEnabled()).thenReturn(true);
        when(odooErpClientService.fetchActiveOrderpoints()).thenReturn(List.of());
        when(odooErpClientService.fetchConfirmedUndeliveredSalesOrders()).thenReturn(List.of());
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

    private OdooHealthService.OdooHealthStatus odooUp() {
        return new OdooHealthService.OdooHealthStatus(
                "Odoo 17", true, "UP", "http://localhost:8070/web/health",
                200, 35L, "Odoo 17 opérationnel (HTTP 200 - pass)", LocalDateTime.now()
        );
    }

    private OdooHealthService.OdooHealthStatus odooDown() {
        return new OdooHealthService.OdooHealthStatus(
                "Odoo 17", false, "DOWN", "http://localhost:8070/web/health",
                null, 3001L, "Odoo 17 inaccessible", LocalDateTime.now()
        );
    }

    private PostgresHealthService.PostgresHealthStatus postgresUp() {
        return new PostgresHealthService.PostgresHealthStatus(
                "PostgreSQL", true, "UP", "aiops_test", true,
                1.0, 10.0, 5L, "PostgreSQL opérationnel", LocalDateTime.now()
        );
    }

    private OrderpointSnapshot orderpoint(
            long opId, long productId, String name, String ref,
            double qtyOnHand, double minQty, boolean active, String detailedType) {
        return new OrderpointSnapshot(
                opId, "OP/" + opId, productId, name, ref, true, detailedType,
                1L, "YourCompany", "WH/Stock", qtyOnHand, qtyOnHand, minQty, active
        );
    }

    private SalesOrderSnapshot salesOrder(
            long orderId, String orderName, String customer, String state,
            LocalDateTime dateOrderUtc, LocalDateTime commitmentDateUtc,
            LocalDateTime expectedDateUtc, String deliveryStatus, List<PickingSnapshot> pickings) {
        return new SalesOrderSnapshot(
                orderId, orderName, 11L, customer, state,
                dateOrderUtc, commitmentDateUtc, expectedDateUtc, deliveryStatus, pickings
        );
    }

    // =========================================================================
    // 8.1 TESTS MM — STOCK_CRITICALLY_LOW
    // =========================================================================

    @Test
    void mmStockAboveOrEqualToMinimumCreatesNoIncident() {
        when(odooErpClientService.fetchActiveOrderpoints()).thenReturn(List.of(
                orderpoint(1L, 101L, "Capteur Pression", "CAP-01", 15.0, 10.0, true, "product"),
                orderpoint(2L, 102L, "Vanne Industrielle", "VAN-02", 10.0, 10.0, true, "product")
        ));

        anomalyDetectionService.detectAnomalies();
        anomalyDetectionService.detectAnomalies();

        assertThat(incidentRepository.count()).isZero();
    }

    @Test
    void mmStockBelowMinimumCreatesHighIncidentAfterConfirmationWithoutDuplicatesAndPreservesJsonContract()
            throws Exception {
        when(odooErpClientService.fetchActiveOrderpoints()).thenReturn(List.of(
                orderpoint(10L, 201L, "Capteur Thermique", "CAP-201", 4.0, 10.0, true, "product")
        ));

        // 1er contrôle : transitoire (1/2) -> aucun incident
        assertThat(anomalyDetectionService.detectAnomalies()).isEmpty();
        assertThat(incidentRepository.count()).isZero();

        // 2e contrôle : confirmation (2/2) -> création de l'incident HIGH / MM
        List<Map<String, Object>> detected = anomalyDetectionService.detectAnomalies();
        assertThat(detected).hasSize(1);
        assertThat(detected.get(0).get("code")).isEqualTo("STOCK_CRITICALLY_LOW");

        // 3e contrôle : anti-doublon actif
        anomalyDetectionService.detectAnomalies();

        List<Incident> all = incidentRepository.findAll();
        assertThat(all).hasSize(1);
        Incident inc = all.get(0);
        assertThat(inc.getAnomalyType()).isEqualTo("STOCK_CRITICALLY_LOW");
        assertThat(inc.getAnomalyKey()).isEqualTo("STOCK_CRITICALLY_LOW:PRODUCT:201:ORDERPOINT:10");
        assertThat(inc.getSeverity()).isEqualTo(IncidentSeverity.HIGH);
        assertThat(inc.getPriority()).isEqualTo(IncidentPriority.CRITICAL); // HIGH + MM => CRITICAL
        assertThat(inc.getStatus()).isEqualTo(IncidentStatus.NEW);
        assertThat(inc.getAffectedService()).isEqualTo("Odoo Purchase");
        assertThat(inc.getErpModule()).isEqualTo("MM");
        assertThat(inc.getBusinessProcess()).isEqualTo("Gestion des achats");
        assertThat(inc.getTitle()).contains("Capteur Thermique").contains("CAP-201").contains("YourCompany");
        assertThat(inc.getDescription())
                .contains("Capteur Thermique")
                .contains("CAP-201")
                .contains("YourCompany")
                .contains("4.00")
                .contains("10.00")
                .contains("6.00")
                .contains("201")
                .contains("10");
        assertThat(inc.getBusinessImpact()).contains("Capteur Thermique").contains("6.00");

        // Historique SYSTEM créé
        List<IncidentHistory> history =
                incidentHistoryRepository.findByIncidentIdOrderByPerformedAtDescIdDesc(inc.getId());
        assertThat(history).singleElement().satisfies(h -> {
            assertThat(h.getAction()).isEqualTo(HistoryAction.CREATED);
            assertThat(h.getPerformedBy()).isEqualTo("SYSTEM");
        });

        // Contrat JSON inchangé : anomalyKey doit être absent de la sérialisation REST
        mockMvc.perform(get("/api/incidents/" + inc.getId()).with(auth.asManager()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.anomalyType").value("STOCK_CRITICALLY_LOW"))
                .andExpect(jsonPath("$.erpModule").value("MM"))
                .andExpect(jsonPath("$.anomalyKey").doesNotExist());
    }

    @Test
    void mmZeroStockCreatesCriticalIncident() {
        when(odooErpClientService.fetchActiveOrderpoints()).thenReturn(List.of(
                orderpoint(11L, 202L, "Relais Sécurité", "REL-202", 0.0, 5.0, true, "product")
        ));

        anomalyDetectionService.detectAnomalies();
        anomalyDetectionService.detectAnomalies();

        Incident inc = incidentRepository.findAll().get(0);
        assertThat(inc.getSeverity()).isEqualTo(IncidentSeverity.CRITICAL);
        assertThat(inc.getPriority()).isEqualTo(IncidentPriority.CRITICAL);
        assertThat(inc.getAnomalyType()).isEqualTo("STOCK_CRITICALLY_LOW");
    }

    @Test
    void mmNoRulesInactiveRuleZeroMinAndNonStorableProductCreateNoIncident() {
        // Aucune règle -> aucun incident (aucun seuil global arbitraire)
        when(odooErpClientService.fetchActiveOrderpoints()).thenReturn(List.of());
        anomalyDetectionService.detectAnomalies();
        anomalyDetectionService.detectAnomalies();
        assertThat(incidentRepository.count()).isZero();

        // Règle inactive, minimum nul, produit non stockable (service/consu) -> aucun incident
        when(odooErpClientService.fetchActiveOrderpoints()).thenReturn(List.of(
                orderpoint(21L, 301L, "Règle Inactive", "INACT", 0.0, 10.0, false, "product"),
                orderpoint(22L, 302L, "Minimum Nul", "MIN0", 0.0, 0.0, true, "product"),
                orderpoint(23L, 303L, "Prestation Service", "SRV", 0.0, 5.0, true, "service"),
                orderpoint(24L, 304L, "Consommable", "CONSU", 0.0, 5.0, true, "consu")
        ));
        anomalyDetectionService.detectAnomalies();
        anomalyDetectionService.detectAnomalies();
        assertThat(incidentRepository.count()).isZero();
    }

    @Test
    void mmMultipleProductsCreateDistinctIncidentsAndRecoveryAutoResolvesOnlyRecoveredNewIncident() {
        OrderpointSnapshot lowA = orderpoint(31L, 401L, "Produit A", "REF-A", 2.0, 10.0, true, "product");
        OrderpointSnapshot lowB = orderpoint(32L, 402L, "Produit B", "REF-B", 0.0, 8.0, true, "product");

        when(odooErpClientService.fetchActiveOrderpoints()).thenReturn(List.of(lowA, lowB));
        anomalyDetectionService.detectAnomalies();
        anomalyDetectionService.detectAnomalies();

        List<Incident> created = incidentRepository.findAll();
        assertThat(created).hasSize(2);
        assertThat(created).extracting(Incident::getAnomalyKey).containsExactlyInAnyOrder(
                "STOCK_CRITICALLY_LOW:PRODUCT:401:ORDERPOINT:31",
                "STOCK_CRITICALLY_LOW:PRODUCT:402:ORDERPOINT:32"
        );

        // Produit A est réapprovisionné (>= 10), Produit B reste en rupture
        OrderpointSnapshot okA = orderpoint(31L, 401L, "Produit A", "REF-A", 12.0, 10.0, true, "product");
        when(odooErpClientService.fetchActiveOrderpoints()).thenReturn(List.of(okA, lowB));
        anomalyDetectionService.detectAnomalies();

        Incident incA = incidentRepository.findAll().stream()
                .filter(i -> "STOCK_CRITICALLY_LOW:PRODUCT:401:ORDERPOINT:31".equals(i.getAnomalyKey()))
                .findFirst().orElseThrow();
        Incident incB = incidentRepository.findAll().stream()
                .filter(i -> "STOCK_CRITICALLY_LOW:PRODUCT:402:ORDERPOINT:32".equals(i.getAnomalyKey()))
                .findFirst().orElseThrow();

        assertThat(incA.getStatus()).isEqualTo(IncidentStatus.RESOLVED);
        assertThat(incA.getResolvedAt()).isNotNull();
        assertThat(incidentHistoryRepository.findByIncidentIdOrderByPerformedAtDescIdDesc(incA.getId()))
                .anySatisfy(h -> {
                    assertThat(h.getAction()).isEqualTo(HistoryAction.AUTO_RESOLVED);
                    assertThat(h.getPerformedBy()).isEqualTo("SYSTEM");
                });

        // Produit B ne doit pas être affecté par la résolution du Produit A
        assertThat(incB.getStatus()).isEqualTo(IncidentStatus.NEW);

        // Réapparition de la rupture sur Produit A après résolution -> création d'un nouvel incident distinct
        when(odooErpClientService.fetchActiveOrderpoints()).thenReturn(List.of(lowA, lowB));
        anomalyDetectionService.detectAnomalies(); // 1/2 pour A
        anomalyDetectionService.detectAnomalies(); // 2/2 pour A

        List<Incident> incidentsForA = incidentRepository.findAll().stream()
                .filter(i -> "STOCK_CRITICALLY_LOW:PRODUCT:401:ORDERPOINT:31".equals(i.getAnomalyKey()))
                .toList();
        assertThat(incidentsForA).hasSize(2);
        assertThat(incidentsForA).filteredOn(i -> i.getStatus() == IncidentStatus.RESOLVED).hasSize(1);
        assertThat(incidentsForA).filteredOn(i -> i.getStatus() == IncidentStatus.NEW).hasSize(1);
    }

    @Test
    void mmInProgressIncidentIsNeverAutoResolvedWhenStockRecovers() {
        Technician tech = technicianRepository.findByActiveTrueOrderByNameAsc().get(0);
        when(odooErpClientService.fetchActiveOrderpoints()).thenReturn(List.of(
                orderpoint(41L, 501L, "Moteur Asynchrone", "MOT-501", 1.0, 6.0, true, "product")
        ));

        anomalyDetectionService.detectAnomalies();
        anomalyDetectionService.detectAnomalies();

        Incident inc = incidentRepository.findAll().get(0);
        incidentService.assignIncident(inc.getId(), tech.getId(), "Amine El Fassi", null);
        incidentInterventionService.takeIncidentInCharge(inc.getId(), tech.getId(), tech.getName(), "Vérification fournisseur");

        // Stock réapprovisionné -> l'incident IN_PROGRESS doit rester intact
        when(odooErpClientService.fetchActiveOrderpoints()).thenReturn(List.of(
                orderpoint(41L, 501L, "Moteur Asynchrone", "MOT-501", 20.0, 6.0, true, "product")
        ));
        anomalyDetectionService.detectAnomalies();

        Incident reloaded = incidentRepository.findById(inc.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(IncidentStatus.IN_PROGRESS);
        assertThat(reloaded.getResolvedAt()).isNull();
    }

    // =========================================================================
    // 8.2 TESTS SD — SALES_ORDER_DELAYED
    // =========================================================================

    @Test
    void sdQuotationDeliveredFutureDateAndNoExploitableDateCreateNoIncident() {
        LocalDateTime nowUtc = LocalDateTime.now(ZoneOffset.UTC);

        when(odooErpClientService.fetchConfirmedUndeliveredSalesOrders()).thenReturn(List.of(
                // 1. Devis non confirmé (draft / sent / cancel)
                salesOrder(101L, "S00101", "Client Draft", "draft",
                        nowUtc.minusDays(5), nowUtc.minusDays(2), null, "pending", List.of()),
                salesOrder(102L, "S00102", "Client Sent", "sent",
                        nowUtc.minusDays(5), nowUtc.minusDays(2), null, "pending", List.of()),
                salesOrder(103L, "S00103", "Client Cancel", "cancel",
                        nowUtc.minusDays(5), nowUtc.minusDays(2), null, "pending", List.of()),
                // 2. Commande confirmée mais déjà totalement livrée
                salesOrder(104L, "S00104", "Client Livré", "sale",
                        nowUtc.minusDays(5), nowUtc.minusDays(2), null, "full", List.of()),
                // 3. Commande confirmée mais date future non dépassée
                salesOrder(105L, "S00105", "Client Future", "sale",
                        nowUtc.minusDays(1), nowUtc.plusDays(2), null, "pending", List.of()),
                // 4. Commande ancienne sans date promise ni picking planifié (expected == date_order)
                salesOrder(106L, "S00106", "Client Sans Date", "sale",
                        nowUtc.minusDays(20), null, nowUtc.minusDays(20), "pending", List.of()),
                // 5. Commande sans commitment_date dont le transfert a une scheduled_date future (même si date_deadline == date_order)
                salesOrder(107L, "S00107", "Client Planifié Futur", "sale",
                        nowUtc.minusHours(2), null, nowUtc.minusHours(2), "pending",
                        List.of(new PickingSnapshot(907L, "WH/OUT/00907", "assigned", "outgoing",
                                nowUtc.plusDays(1), nowUtc.minusHours(2))))
        ));

        anomalyDetectionService.detectAnomalies();
        anomalyDetectionService.detectAnomalies();

        assertThat(incidentRepository.count()).isZero();
    }

    @Test
    void sdConfirmedOverdueUndeliveredOrderCreatesHighAndCriticalIncidentsDistinctly() {
        LocalDateTime nowUtc = LocalDateTime.now(ZoneOffset.UTC);

        // Commande A : en retard de 10 heures (< 48h -> HIGH)
        SalesOrderSnapshot highDelayOrder = salesOrder(
                201L, "S00201", "Atlas Distribution", "sale",
                nowUtc.minusDays(2), nowUtc.minusHours(10), nowUtc.minusHours(10), "pending",
                List.of(new PickingSnapshot(901L, "WH/OUT/00901", "confirmed", "outgoing",
                        nowUtc.minusHours(10), null))
        );

        // Commande B : en retard de 72 heures (>= 48h -> CRITICAL)
        SalesOrderSnapshot criticalDelayOrder = salesOrder(
                202L, "S00202", "Maghreb Logistics", "sale",
                nowUtc.minusDays(6), nowUtc.minusHours(72), nowUtc.minusHours(72), "partial",
                List.of(new PickingSnapshot(902L, "WH/OUT/00902", "assigned", "outgoing",
                        nowUtc.minusHours(72), null))
        );

        when(odooErpClientService.fetchConfirmedUndeliveredSalesOrders())
                .thenReturn(List.of(highDelayOrder, criticalDelayOrder));

        // 1/2 : transitoire
        assertThat(anomalyDetectionService.detectAnomalies()).isEmpty();
        assertThat(incidentRepository.count()).isZero();

        // 2/2 : confirmé -> 2 incidents distincts
        anomalyDetectionService.detectAnomalies();
        // 3e passage : anti-doublon
        anomalyDetectionService.detectAnomalies();

        List<Incident> all = incidentRepository.findAll();
        assertThat(all).hasSize(2);

        Incident incHigh = all.stream()
                .filter(i -> "SALES_ORDER_DELAYED:ORDER:201".equals(i.getAnomalyKey()))
                .findFirst().orElseThrow();
        Incident incCrit = all.stream()
                .filter(i -> "SALES_ORDER_DELAYED:ORDER:202".equals(i.getAnomalyKey()))
                .findFirst().orElseThrow();

        assertThat(incHigh.getAnomalyType()).isEqualTo("SALES_ORDER_DELAYED");
        assertThat(incHigh.getSeverity()).isEqualTo(IncidentSeverity.HIGH);
        assertThat(incHigh.getPriority()).isEqualTo(IncidentPriority.CRITICAL); // HIGH + SD => CRITICAL
        assertThat(incHigh.getAffectedService()).isEqualTo("Odoo Sales");
        assertThat(incHigh.getErpModule()).isEqualTo("SD");
        assertThat(incHigh.getBusinessProcess()).isEqualTo("Gestion des ventes");
        assertThat(incHigh.getTitle()).contains("S00201").contains("Atlas Distribution");
        assertThat(incHigh.getDescription())
                .contains("S00201")
                .contains("Atlas Distribution")
                .contains("201")
                .contains("pending")
                .contains("WH/OUT/00901");

        assertThat(incCrit.getSeverity()).isEqualTo(IncidentSeverity.CRITICAL);
        assertThat(incCrit.getPriority()).isEqualTo(IncidentPriority.CRITICAL);
        assertThat(incCrit.getDescription()).contains("S00202").contains("Maghreb Logistics").contains("partial");
    }

    @Test
    void sdDeliveryCompletedAutoResolvesOnlyMatchingNewIncidentProtectsInProgressAndAllowsReappearance() {
        Technician tech = technicianRepository.findByActiveTrueOrderByNameAsc().get(0);
        LocalDateTime nowUtc = LocalDateTime.now(ZoneOffset.UTC);

        SalesOrderSnapshot orderA = salesOrder(
                301L, "S00301", "Client A", "sale",
                nowUtc.minusDays(3), nowUtc.minusHours(12), null, "pending", List.of()
        );
        SalesOrderSnapshot orderB = salesOrder(
                302L, "S00302", "Client B", "sale",
                nowUtc.minusDays(3), nowUtc.minusHours(12), null, "pending", List.of()
        );

        when(odooErpClientService.fetchConfirmedUndeliveredSalesOrders()).thenReturn(List.of(orderA, orderB));
        anomalyDetectionService.detectAnomalies();
        anomalyDetectionService.detectAnomalies();

        Incident incB = incidentRepository.findAll().stream()
                .filter(i -> "SALES_ORDER_DELAYED:ORDER:302".equals(i.getAnomalyKey()))
                .findFirst().orElseThrow();
        incidentService.assignIncident(incB.getId(), tech.getId(), "Amine El Fassi", null);
        incidentInterventionService.takeIncidentInCharge(incB.getId(), tech.getId(), tech.getName(), "Relance transporteur");

        // Les deux commandes passent en livraison terminée (n'apparaissent plus dans les commandes non livrées)
        when(odooErpClientService.fetchConfirmedUndeliveredSalesOrders()).thenReturn(List.of());
        anomalyDetectionService.detectAnomalies();

        Incident reloadedA = incidentRepository.findAll().stream()
                .filter(i -> "SALES_ORDER_DELAYED:ORDER:301".equals(i.getAnomalyKey()))
                .findFirst().orElseThrow();
        Incident reloadedB = incidentRepository.findById(incB.getId()).orElseThrow();

        // Commande A (NEW) auto-résolue par SYSTEM
        assertThat(reloadedA.getStatus()).isEqualTo(IncidentStatus.RESOLVED);
        assertThat(incidentHistoryRepository.findByIncidentIdOrderByPerformedAtDescIdDesc(reloadedA.getId()))
                .anySatisfy(h -> {
                    assertThat(h.getAction()).isEqualTo(HistoryAction.AUTO_RESOLVED);
                    assertThat(h.getPerformedBy()).isEqualTo("SYSTEM");
                });

        // Commande B (IN_PROGRESS) JAMAIS auto-résolue
        assertThat(reloadedB.getStatus()).isEqualTo(IncidentStatus.IN_PROGRESS);

        // Réapparition du retard sur Commande A (ex : reliquat / nouvelle échéance dépassée) -> nouvel incident créé
        when(odooErpClientService.fetchConfirmedUndeliveredSalesOrders()).thenReturn(List.of(orderA));
        anomalyDetectionService.detectAnomalies();
        anomalyDetectionService.detectAnomalies();

        List<Incident> incidentsForA = incidentRepository.findAll().stream()
                .filter(i -> "SALES_ORDER_DELAYED:ORDER:301".equals(i.getAnomalyKey()))
                .toList();
        assertThat(incidentsForA).hasSize(2);
        assertThat(incidentsForA).filteredOn(i -> i.getStatus() == IncidentStatus.RESOLVED).hasSize(1);
        assertThat(incidentsForA).filteredOn(i -> i.getStatus() == IncidentStatus.NEW).hasSize(1);
    }

    // =========================================================================
    // 8.3 TESTS DE RÉSILIENCE ET ISOLATION DES ERREURS
    // =========================================================================

    @Test
    void resilienceWhenOdooIsUnavailableSkipsRpcCreatesOdooUnavailableAndNeverAutoResolvesErpIncidents() {
        LocalDateTime nowUtc = LocalDateTime.now(ZoneOffset.UTC);

        // Créer d'abord un incident MM et un incident SD en état NEW
        when(odooErpClientService.fetchActiveOrderpoints()).thenReturn(List.of(
                orderpoint(51L, 601L, "Stock Existant", "STK-601", 2.0, 10.0, true, "product")
        ));
        when(odooErpClientService.fetchConfirmedUndeliveredSalesOrders()).thenReturn(List.of(
                salesOrder(602L, "S00602", "Client Existant", "sale",
                        nowUtc.minusDays(2), nowUtc.minusHours(8), null, "pending", List.of())
        ));
        anomalyDetectionService.detectAnomalies();
        anomalyDetectionService.detectAnomalies();
        assertThat(incidentRepository.count()).isEqualTo(2);

        // Odoo devient indisponible : ODOO_UNAVAILABLE doit fonctionner normalement,
        // et les incidents MM & SD existants ne doivent JAMAIS être auto-résolus ni dupliqués.
        when(odooHealthService.checkHealth()).thenReturn(odooDown());
        when(odooErpClientService.fetchActiveOrderpoints()).thenReturn(List.of());
        when(odooErpClientService.fetchConfirmedUndeliveredSalesOrders()).thenReturn(List.of());

        anomalyDetectionService.detectAnomalies(); // 1/2 ODOO_UNAVAILABLE
        anomalyDetectionService.detectAnomalies(); // 2/2 ODOO_UNAVAILABLE

        List<Incident> all = incidentRepository.findAll();
        assertThat(all).hasSize(3);
        assertThat(all).filteredOn(i -> "ODOO_UNAVAILABLE".equals(i.getAnomalyType()))
                .singleElement()
                .satisfies(i -> assertThat(i.getStatus()).isEqualTo(IncidentStatus.NEW));
        assertThat(all).filteredOn(i -> "STOCK_CRITICALLY_LOW".equals(i.getAnomalyType()))
                .singleElement()
                .satisfies(i -> assertThat(i.getStatus()).isEqualTo(IncidentStatus.NEW));
        assertThat(all).filteredOn(i -> "SALES_ORDER_DELAYED".equals(i.getAnomalyType()))
                .singleElement()
                .satisfies(i -> assertThat(i.getStatus()).isEqualTo(IncidentStatus.NEW));
    }

    @Test
    void resilienceWhenOdooDownFromStartNeverCallsErpRpcOrCreatesFalseErpIncident() {
        when(odooHealthService.checkHealth()).thenReturn(odooDown());

        anomalyDetectionService.detectAnomalies();
        anomalyDetectionService.detectAnomalies();

        verify(odooErpClientService, never()).fetchActiveOrderpoints();
        verify(odooErpClientService, never()).fetchConfirmedUndeliveredSalesOrders();

        List<Incident> all = incidentRepository.findAll();
        assertThat(all).singleElement()
                .satisfies(i -> assertThat(i.getAnomalyType()).isEqualTo("ODOO_UNAVAILABLE"));
    }

    @Test
    void resilienceRpcAuthTimeoutInvalidAndIncompleteErrorsNeverCreateFalseIncidentsOrAutoResolve() {
        LocalDateTime nowUtc = LocalDateTime.now(ZoneOffset.UTC);

        // Pré-exister un incident MM et un incident SD en NEW
        when(odooErpClientService.fetchActiveOrderpoints()).thenReturn(List.of(
                orderpoint(61L, 701L, "Composant A", "CMP-701", 1.0, 5.0, true, "product")
        ));
        when(odooErpClientService.fetchConfirmedUndeliveredSalesOrders()).thenReturn(List.of(
                salesOrder(702L, "S00702", "Client Résilience", "sale",
                        nowUtc.minusDays(2), nowUtc.minusHours(5), null, "pending", List.of())
        ));
        anomalyDetectionService.detectAnomalies();
        anomalyDetectionService.detectAnomalies();
        assertThat(incidentRepository.count()).isEqualTo(2);

        List<RuntimeException> failures = List.of(
                new OdooErpAccessException("Échec d'authentification Odoo JSON-RPC"),
                new OdooErpAccessException("Erreur JSON-RPC Odoo"),
                new OdooErpAccessException("Réponse JSON-RPC Odoo illisible ou invalide"),
                new OdooErpAccessException("Odoo JSON-RPC inaccessible ou délai de réponse dépassé"),
                new OdooErpAccessException("Données incomplètes sur une règle de réapprovisionnement Odoo")
        );

        for (RuntimeException failure : failures) {
            doThrow(failure).when(odooErpClientService).fetchActiveOrderpoints();
            doThrow(failure).when(odooErpClientService).fetchConfirmedUndeliveredSalesOrders();
            anomalyDetectionService.detectAnomalies();
        }

        // Aucun nouvel incident parasite et aucune auto-résolution erronée
        List<Incident> all = incidentRepository.findAll();
        assertThat(all).hasSize(2);
        assertThat(all).allSatisfy(i -> assertThat(i.getStatus()).isEqualTo(IncidentStatus.NEW));
    }

    @Test
    void resilienceMmErrorDoesNotBlockSdDetectionAndSdErrorDoesNotBlockMmDetection() {
        LocalDateTime nowUtc = LocalDateTime.now(ZoneOffset.UTC);

        // Cas 1 : MM en échec, SD opérationnel -> l'incident SD doit être créé
        doThrow(new OdooErpAccessException("Erreur RPC MM simulée"))
                .when(odooErpClientService).fetchActiveOrderpoints();
        doReturn(List.of(
                salesOrder(801L, "S00801", "Client Isolé", "sale",
                        nowUtc.minusDays(2), nowUtc.minusHours(6), null, "pending", List.of())
        )).when(odooErpClientService).fetchConfirmedUndeliveredSalesOrders();

        anomalyDetectionService.detectAnomalies();
        anomalyDetectionService.detectAnomalies();

        assertThat(incidentRepository.findAll())
                .singleElement()
                .satisfies(i -> assertThat(i.getAnomalyType()).isEqualTo("SALES_ORDER_DELAYED"));

        // Cas 2 : SD en échec, MM opérationnel -> l'incident MM doit être créé sans résoudre SD
        doThrow(new OdooErpAccessException("Erreur RPC SD simulée"))
                .when(odooErpClientService).fetchConfirmedUndeliveredSalesOrders();
        doReturn(List.of(
                orderpoint(81L, 802L, "Pièce Isolée", "PCE-802", 2.0, 10.0, true, "product")
        )).when(odooErpClientService).fetchActiveOrderpoints();

        anomalyDetectionService.detectAnomalies();
        anomalyDetectionService.detectAnomalies();

        List<Incident> all = incidentRepository.findAll();
        assertThat(all).hasSize(2);
        assertThat(all).filteredOn(i -> "STOCK_CRITICALLY_LOW".equals(i.getAnomalyType()))
                .singleElement()
                .satisfies(i -> assertThat(i.getStatus()).isEqualTo(IncidentStatus.NEW));
        assertThat(all).filteredOn(i -> "SALES_ORDER_DELAYED".equals(i.getAnomalyType()))
                .singleElement()
                .satisfies(i -> assertThat(i.getStatus()).isEqualTo(IncidentStatus.NEW));
    }

    @Test
    void rulesSummaryExposesMmAndSdConfigurationWithoutBreakingRbac() throws Exception {
        mockMvc.perform(get("/api/anomalies/rules").with(auth.asManager()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.consecutiveChecksRequired").value(2))
                .andExpect(jsonPath("$.thresholds.odooSalesDelayGraceMinutes").value(0))
                .andExpect(jsonPath("$.thresholds.odooSalesCriticalDelayHours").value(48))
                .andExpect(jsonPath("$.currentConsecutiveBreaches.STOCK_CRITICALLY_LOW").value(0))
                .andExpect(jsonPath("$.currentConsecutiveBreaches.SALES_ORDER_DELAYED").value(0));

        mockMvc.perform(get("/api/anomalies/rules")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/anomalies/rules").with(auth.asConsultant())).andExpect(status().isForbidden());
    }
}
