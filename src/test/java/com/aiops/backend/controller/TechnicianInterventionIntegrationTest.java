package com.aiops.backend.controller;

import com.aiops.backend.entity.Incident;
import com.aiops.backend.entity.Technician;
import com.aiops.backend.enums.IncidentSeverity;
import com.aiops.backend.enums.IncidentStatus;
import com.aiops.backend.repository.IncidentHistoryRepository;
import com.aiops.backend.repository.IncidentInterventionRepository;
import com.aiops.backend.repository.IncidentRepository;
import com.aiops.backend.repository.TechnicianRepository;
import com.aiops.backend.repository.UserAccountRepository;
import com.aiops.backend.security.AuthTestSupport;
import com.aiops.backend.service.AuthService;
import com.aiops.backend.service.IncidentInterventionService;
import com.aiops.backend.service.IncidentService;
import com.aiops.backend.service.TechnicianService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

// Tests d'intégration de la Phase 9.4 : cycle complet d'intervention technicien et transitions de statut
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class TechnicianInterventionIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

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

    @Autowired
    private AuthTestSupport auth;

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
        technicianService.seedDefaultTechnicians();
        authService.seedDefaultUsers();
    }

    private Incident createIncident(String title, IncidentSeverity severity, String module) {
        Incident incident = new Incident();
        incident.setTitle(title);
        incident.setSeverity(severity);
        incident.setErpModule(module);
        return incidentService.createIncident(incident, "Responsable IT");
    }

    private Incident createAssignedIncident(String title, Technician technician) {
        Incident incident = createIncident(title, IncidentSeverity.HIGH, "MM");
        return incidentService.assignIncident(
                incident.getId(), technician.getId(), "Responsable IT", "Affectation");
    }

    // ---------- 1. Consultation des incidents affectés à un technicien ----------

    @Test
    void getAssignedIncidentsReturnsTechnicianQueueAndHandles404() throws Exception {
        List<Technician> techs = technicianRepository.findByActiveTrueOrderByNameAsc();
        Technician tech1 = techs.get(0);
        Technician tech2 = techs.get(1);

        Incident inc1 = createAssignedIncident("Incident 1", tech1);
        Incident inc2 = createAssignedIncident("Incident 2", tech1);
        createAssignedIncident("Incident 3", tech2);
        createIncident("Non affecté", IncidentSeverity.LOW, "SD");

        incidentInterventionService.takeIncidentInCharge(
                inc1.getId(), tech1.getId(), tech1.getName(), null);

        mockMvc.perform(get("/api/incidents/assigned/" + tech1.getId()).with(auth.asTechnician(tech1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));

        mockMvc.perform(get("/api/incidents/assigned/" + tech1.getId()).with(auth.asTechnician(tech1))
                        .param("status", "IN_PROGRESS"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(inc1.getId()));

        mockMvc.perform(get("/api/incidents/assigned/" + tech1.getId()).with(auth.asTechnician(tech1))
                        .param("status", "NEW"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(inc2.getId()));

        mockMvc.perform(get("/api/incidents/assigned/99999").with(auth.asManager()))
                .andExpect(status().isNotFound());
    }

    // ---------- 2. Prise en charge réussie & refus ----------

    @Test
    void takeInChargeTransitionsToInProgressAndLogsHistory() throws Exception {
        Technician tech = technicianRepository.findByActiveTrueOrderByNameAsc().get(0);
        Incident incident = createAssignedIncident("Panne base Odoo", tech);

        mockMvc.perform(patch("/api/incidents/" + incident.getId() + "/take-charge")
                        .with(auth.asTechnician(tech))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "technicianId": %d,
                                  "performedBy": "%s",
                                  "comment": "Début du diagnostic"
                                }
                                """.formatted(tech.getId(), tech.getName())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.takenInChargeAt").isNotEmpty());

        mockMvc.perform(get("/api/incidents/" + incident.getId() + "/history")
                        .with(auth.asTechnician(tech)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].action").value("TAKEN_IN_CHARGE"))
                .andExpect(jsonPath("$[0].oldValue").value("NEW"))
                .andExpect(jsonPath("$[0].newValue").value("IN_PROGRESS"))
                .andExpect(jsonPath("$[0].performedBy").value(tech.getName()))
                .andExpect(jsonPath("$[0].comment").value("Début du diagnostic"));
    }

    @Test
    void takeInChargeRejectsUnassignedIncidentAndWrongTechnician() throws Exception {
        List<Technician> techs = technicianRepository.findByActiveTrueOrderByNameAsc();
        Technician tech1 = techs.get(0);
        Technician tech2 = techs.get(1);

        // Incident non affecté -> refus 400
        Incident unassigned = createIncident("Non affecté", IncidentSeverity.MEDIUM, "SD");
        mockMvc.perform(patch("/api/incidents/" + unassigned.getId() + "/take-charge")
                        .with(auth.asTechnician(tech1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"technicianId": %d, "performedBy": "%s"}
                                """.formatted(tech1.getId(), tech1.getName())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("affecté")));

        // Mauvais technicien -> refus 400
        Incident assignedToTech1 = createAssignedIncident("Affecté tech 1", tech1);
        mockMvc.perform(patch("/api/incidents/" + assignedToTech1.getId() + "/take-charge")
                        .with(auth.asTechnician(tech2))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"technicianId": %d, "performedBy": "%s"}
                                """.formatted(tech2.getId(), tech2.getName())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("autre technicien")));
    }

    @Test
    void inactiveTechnicianIsRejectedForTakeChargeInterventionAndResolve() throws Exception {
        Technician tech = technicianRepository.findByActiveTrueOrderByNameAsc().get(0);
        Incident incident = createAssignedIncident("Incident tech désactivé", tech);

        // Désactivation du technicien après affectation :
        // rejet au niveau sécurité HTTP (401) ET au niveau service métier (IllegalArgumentException)
        tech.setActive(false);
        technicianRepository.save(tech);

        mockMvc.perform(patch("/api/incidents/" + incident.getId() + "/take-charge")
                        .with(auth.asTechnician(tech))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"technicianId": %d, "performedBy": "%s"}
                                """.formatted(tech.getId(), tech.getName())))
                .andExpect(status().isUnauthorized());

        assertThatThrownBy(() -> incidentInterventionService.takeIncidentInCharge(
                incident.getId(), tech.getId(), tech.getName(), null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("inactif");

        // Réactivation pour prise en charge, puis nouvelle désactivation avant intervention/résolution
        tech.setActive(true);
        technicianRepository.save(tech);
        incidentInterventionService.takeIncidentInCharge(
                incident.getId(), tech.getId(), tech.getName(), null);

        tech.setActive(false);
        technicianRepository.save(tech);

        mockMvc.perform(post("/api/incidents/" + incident.getId() + "/interventions")
                        .with(auth.asTechnician(tech))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "technicianId": %d,
                                  "diagnosis": "CPU saturé",
                                  "actionsTaken": "Analyse",
                                  "report": "En cours",
                                  "performedBy": "%s"
                                }
                                """.formatted(tech.getId(), tech.getName())))
                .andExpect(status().isUnauthorized());

        assertThatThrownBy(() -> incidentInterventionService.addIntervention(
                incident.getId(), tech.getId(), "CPU saturé", "Analyse", "En cours", tech.getName()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("inactif");

        mockMvc.perform(patch("/api/incidents/" + incident.getId() + "/resolve")
                        .with(auth.asTechnician(tech))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "technicianId": %d,
                                  "diagnosis": "CPU saturé",
                                  "actionsTaken": "Redémarrage",
                                  "resolutionReport": "Résolu",
                                  "performedBy": "%s"
                                }
                                """.formatted(tech.getId(), tech.getName())))
                .andExpect(status().isUnauthorized());

        assertThatThrownBy(() -> incidentInterventionService.resolveIncident(
                incident.getId(), tech.getId(), "CPU saturé", "Redémarrage", "Résolu", tech.getName()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("inactif");
    }

    // ---------- 3. Enregistrement et consultation des interventions ----------

    @Test
    void recordAndConsultInterventionsUpdatesIncidentAndHistory() throws Exception {
        Technician tech = technicianRepository.findByActiveTrueOrderByNameAsc().get(0);
        Incident incident = createAssignedIncident("Saturation mémoire JVM", tech);
        incidentInterventionService.takeIncidentInCharge(
                incident.getId(), tech.getId(), tech.getName(), null);

        // Liste vide avant toute intervention
        mockMvc.perform(get("/api/incidents/" + incident.getId() + "/interventions")
                        .with(auth.asTechnician(tech)))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));

        // Première intervention
        mockMvc.perform(post("/api/incidents/" + incident.getId() + "/interventions")
                        .with(auth.asTechnician(tech))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "technicianId": %d,
                                  "diagnosis": "Fuite mémoire détectée sur le connecteur ERP",
                                  "actionsTaken": "Capture heap dump et analyse des threads",
                                  "report": "Cause identifiée dans le pool de connexions",
                                  "performedBy": "%s"
                                }
                                """.formatted(tech.getId(), tech.getName())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.incidentId").value(incident.getId()))
                .andExpect(jsonPath("$.technician.id").value(tech.getId()))
                .andExpect(jsonPath("$.diagnosis").value("Fuite mémoire détectée sur le connecteur ERP"))
                .andExpect(jsonPath("$.actionsTaken").value("Capture heap dump et analyse des threads"))
                .andExpect(jsonPath("$.report").value("Cause identifiée dans le pool de connexions"))
                .andExpect(jsonPath("$.performedBy").value(tech.getName()))
                .andExpect(jsonPath("$.interventionAt").isNotEmpty());

        // Deuxième intervention
        mockMvc.perform(post("/api/incidents/" + incident.getId() + "/interventions")
                        .with(auth.asTechnician(tech))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "technicianId": %d,
                                  "diagnosis": "Pool de connexions saturé confirmé",
                                  "actionsTaken": "Purge du cache et ajustement taille pool",
                                  "report": "Mémoire stabilisée à 42%%",
                                  "performedBy": "%s"
                                }
                                """.formatted(tech.getId(), tech.getName())))
                .andExpect(status().isCreated());

        // Consultation triée du plus récent au plus ancien
        mockMvc.perform(get("/api/incidents/" + incident.getId() + "/interventions")
                        .with(auth.asTechnician(tech)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].report").value("Mémoire stabilisée à 42%"))
                .andExpect(jsonPath("$[1].report").value("Cause identifiée dans le pool de connexions"));

        // Derniers diagnostic/actions/rapport conservés sur Incident (décision D4)
        mockMvc.perform(get("/api/incidents/" + incident.getId())
                        .with(auth.asTechnician(tech)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.diagnosis").value("Pool de connexions saturé confirmé"))
                .andExpect(jsonPath("$.actionsTaken").value("Purge du cache et ajustement taille pool"))
                .andExpect(jsonPath("$.resolutionReport").value("Mémoire stabilisée à 42%"));

        // Historique tracé dans IncidentHistory
        mockMvc.perform(get("/api/incidents/" + incident.getId() + "/history")
                        .with(auth.asTechnician(tech)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].action").value("INTERVENTION_ADDED"))
                .andExpect(jsonPath("$[1].action").value("INTERVENTION_ADDED"));

        // Incident inexistant -> 404 ; données obligatoires manquantes -> 400
        mockMvc.perform(get("/api/incidents/99999/interventions").with(auth.asManager()))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/incidents/" + incident.getId() + "/interventions")
                        .with(auth.asTechnician(tech))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.technicianId").exists())
                .andExpect(jsonPath("$.errors.diagnosis").exists())
                .andExpect(jsonPath("$.errors.actionsTaken").exists())
                .andExpect(jsonPath("$.errors.report").exists())
                .andExpect(jsonPath("$.errors.performedBy").exists());
    }

    // ---------- 4. Résolution après intervention & suppression propre ----------

    @Test
    void resolveAfterInterventionCompletesWorkflowAndLogsHistory() throws Exception {
        Technician tech = technicianRepository.findByActiveTrueOrderByNameAsc().get(0);
        Incident incident = createAssignedIncident("Blocage factures FI", tech);

        incidentInterventionService.takeIncidentInCharge(
                incident.getId(), tech.getId(), tech.getName(), null);

        // Sans intervention préalable ni diagnostic/actions : refus 400
        mockMvc.perform(patch("/api/incidents/" + incident.getId() + "/resolve")
                        .with(auth.asTechnician(tech))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "technicianId": %d,
                                  "resolutionReport": "Tentative sans intervention",
                                  "performedBy": "%s"
                                }
                                """.formatted(tech.getId(), tech.getName())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("intervention")));

        // Enregistrement d'une intervention puis résolution
        incidentInterventionService.addIntervention(
                incident.getId(),
                tech.getId(),
                "Verrou base sur table factures",
                "Libération du verrou et relance batch",
                "Facturation débloquée",
                tech.getName()
        );

        mockMvc.perform(patch("/api/incidents/" + incident.getId() + "/resolve")
                        .with(auth.asTechnician(tech))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "technicianId": %d,
                                  "resolutionReport": "Incident résolu et vérifié avec le métier FI",
                                  "performedBy": "%s"
                                }
                                """.formatted(tech.getId(), tech.getName())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RESOLVED"))
                .andExpect(jsonPath("$.resolvedAt").isNotEmpty())
                .andExpect(jsonPath("$.resolutionReport")
                        .value("Incident résolu et vérifié avec le métier FI"));

        mockMvc.perform(get("/api/incidents/" + incident.getId() + "/history")
                        .with(auth.asTechnician(tech)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].action").value("RESOLVED"))
                .andExpect(jsonPath("$[0].oldValue").value("IN_PROGRESS"))
                .andExpect(jsonPath("$[0].newValue").value("RESOLVED"))
                .andExpect(jsonPath("$[0].performedBy").value(tech.getName()));

        // Suppression d'un incident ayant des interventions : aucune erreur FK
        mockMvc.perform(delete("/api/incidents/" + incident.getId())
                        .with(auth.asManager())
                        .param("performedBy", "Responsable IT"))
                .andExpect(status().isNoContent());

        assertThat(incidentInterventionRepository.findByIncidentIdOrderByInterventionAtDescIdDesc(
                incident.getId())).isEmpty();
    }

    @Test
    void resolveWithInlineInterventionDetailsRecordsClosingIntervention() throws Exception {
        Technician tech = technicianRepository.findByActiveTrueOrderByNameAsc().get(0);
        Incident incident = createAssignedIncident("Service batch arrêté", tech);
        incidentInterventionService.takeIncidentInCharge(
                incident.getId(), tech.getId(), tech.getName(), null);

        mockMvc.perform(patch("/api/incidents/" + incident.getId() + "/resolve")
                        .with(auth.asTechnician(tech))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "technicianId": %d,
                                  "diagnosis": "Service Windows arrêté suite mise à jour",
                                  "actionsTaken": "Redémarrage service et contrôle logs",
                                  "resolutionReport": "Batch opérationnel",
                                  "performedBy": "%s"
                                }
                                """.formatted(tech.getId(), tech.getName())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RESOLVED"))
                .andExpect(jsonPath("$.diagnosis").value("Service Windows arrêté suite mise à jour"));

        mockMvc.perform(get("/api/incidents/" + incident.getId() + "/interventions")
                        .with(auth.asTechnician(tech)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].report").value("Batch opérationnel"));
    }

    // ---------- 5. Refus des transitions de statut invalides (HTTP 409) ----------

    @Test
    void invalidStatusTransitionsAreRejectedWith409Conflict() throws Exception {
        Technician tech = technicianRepository.findByActiveTrueOrderByNameAsc().get(0);
        Incident incident = createAssignedIncident("Test transitions", tech);

        // En statut NEW : impossible d'ajouter une intervention ou de résoudre via /resolve
        mockMvc.perform(post("/api/incidents/" + incident.getId() + "/interventions")
                        .with(auth.asTechnician(tech))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "technicianId": %d,
                                  "diagnosis": "Diag",
                                  "actionsTaken": "Actions",
                                  "report": "Rapport",
                                  "performedBy": "%s"
                                }
                                """.formatted(tech.getId(), tech.getName())))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409));

        mockMvc.perform(patch("/api/incidents/" + incident.getId() + "/resolve")
                        .with(auth.asTechnician(tech))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "technicianId": %d,
                                  "diagnosis": "Diag",
                                  "actionsTaken": "Actions",
                                  "resolutionReport": "Rapport",
                                  "performedBy": "%s"
                                }
                                """.formatted(tech.getId(), tech.getName())))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409));

        // Passage à IN_PROGRESS
        incidentInterventionService.takeIncidentInCharge(
                incident.getId(), tech.getId(), tech.getName(), null);

        // Deuxième take-charge -> 409
        mockMvc.perform(patch("/api/incidents/" + incident.getId() + "/take-charge")
                        .with(auth.asTechnician(tech))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"technicianId": %d, "performedBy": "%s"}
                                """.formatted(tech.getId(), tech.getName())))
                .andExpect(status().isConflict());

        // IN_PROGRESS -> NEW -> 409
        mockMvc.perform(patch("/api/incidents/" + incident.getId() + "/status")
                        .with(auth.asManager())
                        .param("status", "NEW"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409));

        // Passage à RESOLVED
        incidentInterventionService.resolveIncident(
                incident.getId(), tech.getId(), "Diag", "Actions", "Résolu", tech.getName());

        // RESOLVED -> NEW -> 409
        mockMvc.perform(patch("/api/incidents/" + incident.getId() + "/status")
                        .with(auth.asManager())
                        .param("status", "NEW"))
                .andExpect(status().isConflict());

        // Réouverture RESOLVED -> IN_PROGRESS autorisée et réinitialise resolvedAt
        mockMvc.perform(patch("/api/incidents/" + incident.getId() + "/status")
                        .with(auth.asManager())
                        .param("status", "IN_PROGRESS")
                        .param("performedBy", "Responsable IT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.resolvedAt").isEmpty());

        // Passage à CLOSED (état terminal)
        mockMvc.perform(patch("/api/incidents/" + incident.getId() + "/status")
                        .with(auth.asManager())
                        .param("status", "CLOSED")
                        .param("performedBy", "Responsable IT"))
                .andExpect(status().isOk());

        // CLOSED -> NEW / IN_PROGRESS / RESOLVED : tous refusés (409)
        for (IncidentStatus target : List.of(
                IncidentStatus.NEW, IncidentStatus.IN_PROGRESS, IncidentStatus.RESOLVED)) {
            mockMvc.perform(patch("/api/incidents/" + incident.getId() + "/status")
                            .with(auth.asManager())
                            .param("status", target.name()))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.status").value(409));
        }
    }
}
