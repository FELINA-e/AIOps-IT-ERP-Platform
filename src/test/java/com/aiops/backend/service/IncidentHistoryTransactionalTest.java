package com.aiops.backend.service;

import com.aiops.backend.dto.ErpQualificationRequest;
import com.aiops.backend.entity.Incident;
import com.aiops.backend.entity.Technician;
import com.aiops.backend.enums.BusinessCriticality;
import com.aiops.backend.enums.IncidentPriority;
import com.aiops.backend.enums.IncidentSeverity;
import com.aiops.backend.enums.IncidentStatus;
import com.aiops.backend.repository.IncidentHistoryRepository;
import com.aiops.backend.repository.IncidentInterventionRepository;
import com.aiops.backend.repository.IncidentRepository;
import com.aiops.backend.repository.TechnicianRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

// Vérifie la cohérence transactionnelle entre les actions sur Incident et leur historique
@SpringBootTest
@ActiveProfiles("test")
class IncidentHistoryTransactionalTest {

    @Autowired
    private IncidentService incidentService;

    @Autowired
    private IncidentInterventionService incidentInterventionService;

    @Autowired
    private ErpQualificationService erpQualificationService;

    @Autowired
    private IncidentRepository incidentRepository;

    @Autowired
    private IncidentInterventionRepository incidentInterventionRepository;

    @Autowired
    private TechnicianRepository technicianRepository;

    @Autowired
    private TechnicianService technicianService;

    @MockitoSpyBean
    private IncidentHistoryRepository incidentHistoryRepository;

    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    @BeforeEach
    void cleanIsolatedDatabase() {
        assertThat(datasourceUrl).startsWith("jdbc:h2:mem:");
        reset(incidentHistoryRepository);
        incidentInterventionRepository.deleteAll();
        incidentHistoryRepository.deleteAll();
        incidentRepository.deleteAll();
    }

    @Test
    void createIncidentRollsBackWhenHistoryWriteFails() {
        doThrow(new RuntimeException("Échec simulé lors de l'écriture de l'historique"))
                .when(incidentHistoryRepository).save(any());

        Incident incident = new Incident();
        incident.setTitle("Incident annulé");
        incident.setSeverity(IncidentSeverity.HIGH);

        assertThatThrownBy(() -> incidentService.createIncident(incident, "Responsable IT"))
                .isInstanceOf(RuntimeException.class);

        reset(incidentHistoryRepository);
        assertThat(incidentRepository.count()).isZero();
        assertThat(incidentHistoryRepository.count()).isZero();
    }

    @Test
    void updateStatusRollsBackWhenHistoryWriteFails() {
        Incident incident = new Incident();
        incident.setTitle("Incident statut atomique");
        incident.setSeverity(IncidentSeverity.MEDIUM);
        Incident saved = incidentService.createIncident(incident, "Responsable IT");

        doThrow(new RuntimeException("Échec simulé lors de l'écriture de l'historique"))
                .when(incidentHistoryRepository).save(any());

        assertThatThrownBy(() -> incidentService.updateIncidentStatus(
                saved.getId(), IncidentStatus.RESOLVED, "Tech 1", "Tentative"))
                .isInstanceOf(RuntimeException.class);

        reset(incidentHistoryRepository);
        Incident reloaded = incidentRepository.findById(saved.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(IncidentStatus.NEW);
        assertThat(reloaded.getResolvedAt()).isNull();
        assertThat(incidentHistoryRepository
                .findByIncidentIdOrderByPerformedAtDescIdDesc(saved.getId()))
                .hasSize(1);
    }

    @Test
    void deleteIncidentRollsBackWhenDeletionTraceFails() {
        Incident incident = new Incident();
        incident.setTitle("Incident suppression atomique");
        incident.setSeverity(IncidentSeverity.LOW);
        Incident saved = incidentService.createIncident(incident, "Responsable IT");

        doThrow(new RuntimeException("Échec simulé lors de l'enregistrement de suppression"))
                .when(incidentHistoryRepository).save(any());

        assertThatThrownBy(() -> incidentService.deleteIncident(
                saved.getId(), "Responsable IT", "Tentative"))
                .isInstanceOf(RuntimeException.class);

        reset(incidentHistoryRepository);
        assertThat(incidentRepository.findById(saved.getId())).isPresent();
        assertThat(incidentHistoryRepository
                .findByIncidentIdOrderByPerformedAtDescIdDesc(saved.getId()))
                .hasSize(1);
    }

    @Test
    void resolveAutomaticIncidentRollsBackWhenHistoryWriteFails() {
        Incident saved = incidentService.createAutomaticIncident(
                "CPU élevé", "Anomalie", IncidentSeverity.HIGH, "CPU");

        doThrow(new RuntimeException("Échec simulé lors de l'historique auto-résolution"))
                .when(incidentHistoryRepository).save(any());

        assertThatThrownBy(() -> incidentService.resolveAutomaticIncident("CPU"))
                .isInstanceOf(RuntimeException.class);

        reset(incidentHistoryRepository);
        Incident reloaded = incidentRepository.findById(saved.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(IncidentStatus.NEW);
        assertThat(reloaded.getResolvedAt()).isNull();
    }

    @Test
    void assignIncidentRollsBackWhenHistoryWriteFails() {
        technicianService.seedDefaultTechnicians();
        Technician technician = technicianRepository.findByActiveTrueOrderByNameAsc().get(0);

        Incident incident = new Incident();
        incident.setTitle("Incident affectation atomique");
        incident.setSeverity(IncidentSeverity.HIGH);
        Incident saved = incidentService.createIncident(incident, "Responsable IT");

        doThrow(new RuntimeException("Échec simulé lors de l'historique d'affectation"))
                .when(incidentHistoryRepository).save(any());

        assertThatThrownBy(() -> incidentService.assignIncident(
                saved.getId(), technician.getId(), "Responsable IT", "Tentative"))
                .isInstanceOf(RuntimeException.class);

        reset(incidentHistoryRepository);
        Incident reloaded = incidentRepository.findById(saved.getId()).orElseThrow();
        assertThat(reloaded.getAssignedTechnician()).isNull();
        assertThat(reloaded.getAssignedAt()).isNull();
        assertThat(incidentHistoryRepository
                .findByIncidentIdOrderByPerformedAtDescIdDesc(saved.getId()))
                .hasSize(1);
    }

    @Test
    void updatePriorityRollsBackWhenHistoryWriteFails() {
        Incident incident = new Incident();
        incident.setTitle("Incident priorité atomique");
        incident.setSeverity(IncidentSeverity.LOW);
        Incident saved = incidentService.createIncident(incident, "Responsable IT");

        doThrow(new RuntimeException("Échec simulé lors de l'historique de priorité"))
                .when(incidentHistoryRepository).save(any());

        assertThatThrownBy(() -> incidentService.updateIncidentPriority(
                saved.getId(), IncidentPriority.CRITICAL, "Responsable IT", "Tentative"))
                .isInstanceOf(RuntimeException.class);

        reset(incidentHistoryRepository);
        Incident reloaded = incidentRepository.findById(saved.getId()).orElseThrow();
        assertThat(reloaded.getPriority()).isEqualTo(IncidentPriority.LOW);
        assertThat(incidentHistoryRepository
                .findByIncidentIdOrderByPerformedAtDescIdDesc(saved.getId()))
                .hasSize(1);
    }

    @Test
    void takeInChargeRollsBackWhenHistoryWriteFails() {
        technicianService.seedDefaultTechnicians();
        Technician technician = technicianRepository.findByActiveTrueOrderByNameAsc().get(0);

        Incident incident = new Incident();
        incident.setTitle("Prise en charge atomique");
        incident.setSeverity(IncidentSeverity.HIGH);
        Incident saved = incidentService.createIncident(incident, "Responsable IT");
        incidentService.assignIncident(saved.getId(), technician.getId(), "Responsable IT", null);

        doThrow(new RuntimeException("Échec simulé lors de l'historique de prise en charge"))
                .when(incidentHistoryRepository).save(any());

        assertThatThrownBy(() -> incidentInterventionService.takeIncidentInCharge(
                saved.getId(), technician.getId(), technician.getName(), "Démarrage"))
                .isInstanceOf(RuntimeException.class);

        reset(incidentHistoryRepository);
        Incident reloaded = incidentRepository.findById(saved.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(IncidentStatus.NEW);
        assertThat(reloaded.getTakenInChargeAt()).isNull();
    }

    @Test
    void addInterventionRollsBackWhenHistoryWriteFails() {
        technicianService.seedDefaultTechnicians();
        Technician technician = technicianRepository.findByActiveTrueOrderByNameAsc().get(0);

        Incident incident = new Incident();
        incident.setTitle("Intervention atomique");
        incident.setSeverity(IncidentSeverity.HIGH);
        Incident saved = incidentService.createIncident(incident, "Responsable IT");
        incidentService.assignIncident(saved.getId(), technician.getId(), "Responsable IT", null);
        incidentInterventionService.takeIncidentInCharge(
                saved.getId(), technician.getId(), technician.getName(), null);

        doThrow(new RuntimeException("Échec simulé lors de l'historique d'intervention"))
                .when(incidentHistoryRepository).save(any());

        assertThatThrownBy(() -> incidentInterventionService.addIntervention(
                saved.getId(), technician.getId(), "Diag", "Actions", "Rapport", technician.getName()))
                .isInstanceOf(RuntimeException.class);

        reset(incidentHistoryRepository);
        assertThat(incidentInterventionRepository.count()).isZero();
        Incident reloaded = incidentRepository.findById(saved.getId()).orElseThrow();
        assertThat(reloaded.getDiagnosis()).isNull();
        assertThat(reloaded.getActionsTaken()).isNull();
        assertThat(reloaded.getResolutionReport()).isNull();
    }

    @Test
    void resolveIncidentRollsBackWhenHistoryWriteFails() {
        technicianService.seedDefaultTechnicians();
        Technician technician = technicianRepository.findByActiveTrueOrderByNameAsc().get(0);

        Incident incident = new Incident();
        incident.setTitle("Résolution atomique");
        incident.setSeverity(IncidentSeverity.HIGH);
        Incident saved = incidentService.createIncident(incident, "Responsable IT");
        incidentService.assignIncident(saved.getId(), technician.getId(), "Responsable IT", null);
        incidentInterventionService.takeIncidentInCharge(
                saved.getId(), technician.getId(), technician.getName(), null);
        incidentInterventionService.addIntervention(
                saved.getId(), technician.getId(), "Diag 1", "Action 1", "Rapport 1", technician.getName());

        doThrow(new RuntimeException("Échec simulé lors de l'historique de résolution"))
                .when(incidentHistoryRepository).save(any());

        assertThatThrownBy(() -> incidentInterventionService.resolveIncident(
                saved.getId(), technician.getId(), null, null, "Rapport final", technician.getName()))
                .isInstanceOf(RuntimeException.class);

        reset(incidentHistoryRepository);
        Incident reloaded = incidentRepository.findById(saved.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(IncidentStatus.IN_PROGRESS);
        assertThat(reloaded.getResolvedAt()).isNull();
        assertThat(reloaded.getResolutionReport()).isEqualTo("Rapport 1");
    }

    @Test
    void qualifyIncidentRollsBackWhenHistoryWriteFails() {
        Incident incident = new Incident();
        incident.setTitle("Qualification ERP atomique");
        incident.setSeverity(IncidentSeverity.HIGH);
        Incident saved = incidentService.createIncident(incident, "Responsable IT");

        doThrow(new RuntimeException("Échec simulé lors de l'historique de qualification ERP"))
                .when(incidentHistoryRepository).save(any());

        ErpQualificationRequest request = new ErpQualificationRequest(
                "FI",
                "Clôture comptable",
                "Blocage des écritures mensuelles",
                BusinessCriticality.CRITICAL,
                "Confirmé avec la direction financière",
                "Consultant ERP Nadia"
        );

        assertThatThrownBy(() -> erpQualificationService.qualifyIncident(saved.getId(), request))
                .isInstanceOf(RuntimeException.class);

        reset(incidentHistoryRepository);
        Incident reloaded = incidentRepository.findById(saved.getId()).orElseThrow();
        assertThat(reloaded.getErpModule()).isNull();
        assertThat(reloaded.getBusinessCriticality()).isNull();
        assertThat(reloaded.getErpQualifiedAt()).isNull();
        assertThat(reloaded.getErpQualifiedBy()).isNull();
    }

    @Test
    void updateErpQualificationRollsBackWhenHistoryWriteFails() {
        Incident incident = new Incident();
        incident.setTitle("Modification qualification ERP atomique");
        incident.setSeverity(IncidentSeverity.MEDIUM);
        Incident saved = incidentService.createIncident(incident, "Responsable IT");

        erpQualificationService.qualifyIncident(saved.getId(), new ErpQualificationRequest(
                "MM",
                "Gestion des achats",
                "Retard commandes fournisseurs",
                BusinessCriticality.MEDIUM,
                "Analyse initiale",
                "Consultant ERP 1"
        ));

        doThrow(new RuntimeException("Échec simulé lors de la mise à jour historique ERP"))
                .when(incidentHistoryRepository).save(any());

        ErpQualificationRequest update = new ErpQualificationRequest(
                "SD",
                "Gestion des ventes",
                "Impact expéditions clients",
                BusinessCriticality.HIGH,
                "Réévaluation métier",
                "Consultant ERP 2"
        );

        assertThatThrownBy(() -> erpQualificationService.updateQualification(saved.getId(), update))
                .isInstanceOf(RuntimeException.class);

        reset(incidentHistoryRepository);
        Incident reloaded = incidentRepository.findById(saved.getId()).orElseThrow();
        assertThat(reloaded.getErpModule()).isEqualTo("MM");
        assertThat(reloaded.getBusinessProcess()).isEqualTo("Gestion des achats");
        assertThat(reloaded.getBusinessCriticality()).isEqualTo(BusinessCriticality.MEDIUM);
        assertThat(reloaded.getErpQualifiedBy()).isEqualTo("Consultant ERP 1");
    }
}
