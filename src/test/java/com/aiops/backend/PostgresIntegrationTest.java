package com.aiops.backend;

import com.aiops.backend.dto.ErpIncidentSummaryResponse;
import com.aiops.backend.dto.ErpQualificationRequest;
import com.aiops.backend.dto.ErpQualificationResponse;
import com.aiops.backend.dto.IncidentHistoryResponse;
import com.aiops.backend.dto.InterventionResponse;
import com.aiops.backend.entity.Incident;
import com.aiops.backend.entity.IncidentHistory;
import com.aiops.backend.entity.Technician;
import com.aiops.backend.enums.BusinessCriticality;
import com.aiops.backend.enums.HistoryAction;
import com.aiops.backend.enums.IncidentPriority;
import com.aiops.backend.enums.IncidentSeverity;
import com.aiops.backend.enums.IncidentStatus;
import com.aiops.backend.repository.IncidentHistoryRepository;
import com.aiops.backend.repository.IncidentInterventionRepository;
import com.aiops.backend.repository.IncidentRepository;
import com.aiops.backend.repository.TechnicianRepository;
import com.aiops.backend.repository.UserAccountRepository;
import com.aiops.backend.service.AuthService;
import com.aiops.backend.service.DashboardService;
import com.aiops.backend.service.ErpQualificationService;
import com.aiops.backend.service.IncidentHistoryService;
import com.aiops.backend.service.IncidentInterventionService;
import com.aiops.backend.service.IncidentService;
import com.aiops.backend.service.TechnicianService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// Suite d'intégration PostgreSQL (opt-in uniquement via -Daiops.pg.test=true).
// Cible exclusivement la base dédiée aiops_it_test et ne nettoie que ses propres enregistrements.
@SpringBootTest
@ActiveProfiles("postgres-test")
@EnabledIfSystemProperty(named = "aiops.pg.test", matches = "true")
class PostgresIntegrationTest {

    @Autowired
    private IncidentService incidentService;

    @Autowired
    private IncidentHistoryService incidentHistoryService;

    @Autowired
    private IncidentInterventionService incidentInterventionService;

    @Autowired
    private ErpQualificationService erpQualificationService;

    @Autowired
    private TechnicianService technicianService;

    @Autowired
    private DashboardService dashboardService;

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

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    // Garde-fou strict : vérifie l'URL et la base réelle côté PostgreSQL avant toute opération
    private void assertIsolatedPostgresDatabase() {
        assertThat(datasourceUrl).startsWith("jdbc:postgresql://");
        assertThat(datasourceUrl).endsWith("/aiops_it_test");
        String currentDatabase = jdbcTemplate.queryForObject("SELECT current_database()", String.class);
        assertThat(currentDatabase).isEqualTo("aiops_it_test");
    }

    @Test
    void schemaTablesAndForeignKeysExistOnPostgres() {
        assertIsolatedPostgresDatabase();

        List<String> tables = jdbcTemplate.queryForList(
                "SELECT table_name FROM information_schema.tables "
                        + "WHERE table_schema = 'public'",
                String.class
        );
        assertThat(tables).contains(
                "incidents",
                "technicians",
                "incident_interventions",
                "incident_history",
                "user_accounts"
        );

        // Vérifie la présence des contraintes de clés étrangères attendues
        List<String> fkTables = jdbcTemplate.queryForList(
                "SELECT table_name FROM information_schema.table_constraints "
                        + "WHERE constraint_type = 'FOREIGN KEY' AND table_schema = 'public'",
                String.class
        );
        assertThat(fkTables).contains(
                "incidents", "incident_interventions", "incident_history", "user_accounts");

        // Vérifie le seeding idempotent des comptes utilisateurs liés aux techniciens
        authService.seedDefaultUsers();
        long accountCountBefore = userAccountRepository.count();
        authService.seedDefaultUsers();
        assertThat(userAccountRepository.count()).isEqualTo(accountCountBefore);
        assertThat(accountCountBefore).isGreaterThanOrEqualTo(6L);
    }

    @Test
    void fullIncidentLifecyclePersistsAndCleansOnlyOwnRecordsOnPostgres() {
        assertIsolatedPostgresDatabase();

        // 1. Techniciens actifs persistés sans doublon
        technicianService.seedDefaultTechnicians();
        long techCountBefore = technicianRepository.count();
        technicianService.seedDefaultTechnicians();
        assertThat(technicianRepository.count()).isEqualTo(techCountBefore);

        List<Technician> activeTechnicians = technicianRepository.findByActiveTrueOrderByNameAsc();
        assertThat(activeTechnicians).hasSizeGreaterThanOrEqualTo(2);
        Technician tech1 = activeTechnicians.get(0);
        Technician tech2 = activeTechnicians.get(1);

        Long createdIncidentId = null;
        Long unqualifiedIncidentId = null;
        try {
            // 2. Création de deux incidents (un qui sera qualifié FI, un sans module ERP)
            Incident incident = new Incident();
            incident.setTitle("PG-IT Vérification bout en bout");
            incident.setDescription("Test d'intégration PostgreSQL isolé");
            incident.setSeverity(IncidentSeverity.HIGH);
            Incident created = incidentService.createIncident(incident, "Audit PG");
            createdIncidentId = created.getId();
            assertThat(createdIncidentId).isNotNull();

            Incident noModule = new Incident();
            noModule.setTitle("PG-IT Incident sans module");
            noModule.setSeverity(IncidentSeverity.LOW);
            unqualifiedIncidentId = incidentService.createIncident(noModule, "Audit PG").getId();

            // 3. Affectation et réaffectation
            incidentService.assignIncident(createdIncidentId, tech1.getId(), "Responsable IT", "Affectation 1");
            Incident reassigned = incidentService.assignIncident(
                    createdIncidentId, tech2.getId(), "Responsable IT", "Réaffectation 2");
            assertThat(reassigned.getAssignedTechnician().getId()).isEqualTo(tech2.getId());

            // 4. Modification de priorité
            Incident reprioritized = incidentService.updateIncidentPriority(
                    createdIncidentId, IncidentPriority.CRITICAL, "Responsable IT", "Escalade PG");
            assertThat(reprioritized.getPriority()).isEqualTo(IncidentPriority.CRITICAL);

            // 5. Prise en charge, intervention et résolution
            Incident inProgress = incidentInterventionService.takeIncidentInCharge(
                    createdIncidentId, tech2.getId(), tech2.getName(), "Démarrage PG");
            assertThat(inProgress.getStatus()).isEqualTo(IncidentStatus.IN_PROGRESS);

            InterventionResponse intervention = incidentInterventionService.addIntervention(
                    createdIncidentId,
                    tech2.getId(),
                    "Diagnostic PG",
                    "Actions PG",
                    "Rapport PG",
                    tech2.getName()
            );
            assertThat(intervention.id()).isNotNull();

            Incident resolved = incidentInterventionService.resolveIncident(
                    createdIncidentId, tech2.getId(), null, null, "Résolution PG", tech2.getName());
            assertThat(resolved.getStatus()).isEqualTo(IncidentStatus.RESOLVED);

            // 6. Qualification ERP + filtres Specification (LOWER / TRIM / LIKE sur PostgreSQL)
            ErpQualificationResponse qualified = erpQualificationService.qualifyIncident(
                    createdIncidentId,
                    new ErpQualificationRequest(
                            "FI",
                            "Clôture comptable PG",
                            "Impact clôture PG",
                            BusinessCriticality.CRITICAL,
                            "Qualification validée sur PostgreSQL",
                            "Consultant ERP PG"
                    )
            );
            assertThat(qualified.qualified()).isTrue();
            assertThat(qualified.severity()).isEqualTo(IncidentSeverity.HIGH);
            assertThat(qualified.priority()).isEqualTo(IncidentPriority.CRITICAL);

            List<Incident> filtered = incidentService.getIncidents(
                    IncidentStatus.RESOLVED,
                    IncidentPriority.CRITICAL,
                    "FI",
                    tech2.getId(),
                    "clôture",
                    true
            );
            assertThat(filtered).extracting(Incident::getId).contains(createdIncidentId);

            List<ErpIncidentSummaryResponse> nonDetermine =
                    erpQualificationService.getIncidentsByErpCriteria("NON_DETERMINE", null, false);
            assertThat(nonDetermine).extracting(ErpIncidentSummaryResponse::id)
                    .contains(unqualifiedIncidentId)
                    .doesNotContain(createdIncidentId);

            // 7. Statistiques dashboard cohérentes sur PostgreSQL
            Map<String, Object> stats = dashboardService.getDashboardStatistics();
            long total = ((Number) stats.get("totalIncidents")).longValue();
            @SuppressWarnings("unchecked")
            Map<String, Long> byModule = (Map<String, Long>) stats.get("incidentsByErpModule");
            long moduleSum = byModule.values().stream().mapToLong(Long::longValue).sum();
            assertThat(moduleSum).isEqualTo(total);

            // 8. Historique complet persisté et ordonné
            List<IncidentHistoryResponse> history =
                    incidentHistoryService.getHistoryForIncident(createdIncidentId);
            assertThat(history).extracting(IncidentHistoryResponse::action).contains(
                    HistoryAction.CREATED,
                    HistoryAction.ASSIGNED,
                    HistoryAction.REASSIGNED,
                    HistoryAction.PRIORITY_CHANGED,
                    HistoryAction.TAKEN_IN_CHARGE,
                    HistoryAction.INTERVENTION_ADDED,
                    HistoryAction.RESOLVED,
                    HistoryAction.ERP_QUALIFIED
            );

            // 9. Suppression propre (FK interventions + détachement historique + trace DELETED)
            incidentService.deleteIncident(createdIncidentId, "Audit PG", "Nettoyage fin de test");
            assertThat(incidentRepository.findById(createdIncidentId)).isEmpty();
            assertThat(incidentInterventionRepository
                    .findByIncidentIdOrderByInterventionAtDescIdDesc(createdIncidentId)).isEmpty();

            List<IncidentHistory> durableTrace =
                    incidentHistoryRepository.findByIncidentReferenceIdOrderByPerformedAtDescIdDesc(
                            createdIncidentId);
            assertThat(durableTrace).isNotEmpty();
            assertThat(durableTrace.get(0).getAction()).isEqualTo(HistoryAction.DELETED);

            // Nettoyage des seules données générées par ce test
            incidentHistoryRepository.deleteAll(durableTrace);
            createdIncidentId = null;

            incidentService.deleteIncident(unqualifiedIncidentId, "Audit PG", "Nettoyage fin de test");
            incidentHistoryRepository.deleteAll(
                    incidentHistoryRepository.findByIncidentReferenceIdOrderByPerformedAtDescIdDesc(
                            unqualifiedIncidentId));
            unqualifiedIncidentId = null;
        } finally {
            cleanupOwnIncident(createdIncidentId);
            cleanupOwnIncident(unqualifiedIncidentId);
        }
    }

    @Test
    void transactionalRollbackWorksOnPostgres() {
        assertIsolatedPostgresDatabase();

        AtomicReference<Long> rolledBackId = new AtomicReference<>();

        assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(status -> {
            Incident incident = new Incident();
            incident.setTitle("PG-IT Rollback vérifié");
            incident.setSeverity(IncidentSeverity.MEDIUM);
            Incident saved = incidentService.createIncident(incident, "Audit PG");
            rolledBackId.set(saved.getId());
            throw new IllegalStateException("Rollback volontaire de test PostgreSQL");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(rolledBackId.get()).isNotNull();
        assertThat(incidentRepository.findById(rolledBackId.get())).isEmpty();
        assertThat(incidentHistoryRepository
                .findByIncidentReferenceIdOrderByPerformedAtDescIdDesc(rolledBackId.get()))
                .isEmpty();
    }

    private void cleanupOwnIncident(Long incidentId) {
        if (incidentId == null) {
            return;
        }
        if (incidentRepository.existsById(incidentId)) {
            incidentService.deleteIncident(incidentId, "Audit PG", "Nettoyage erreur");
        }
        List<IncidentHistory> leftover =
                incidentHistoryRepository.findByIncidentReferenceIdOrderByPerformedAtDescIdDesc(incidentId);
        if (!leftover.isEmpty()) {
            incidentHistoryRepository.deleteAll(leftover);
        }
    }
}
