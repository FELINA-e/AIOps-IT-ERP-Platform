package com.aiops.backend.controller;

import com.aiops.backend.entity.Incident;
import com.aiops.backend.entity.Technician;
import com.aiops.backend.enums.IncidentPriority;
import com.aiops.backend.enums.IncidentSeverity;
import com.aiops.backend.enums.IncidentStatus;
import com.aiops.backend.repository.IncidentHistoryRepository;
import com.aiops.backend.repository.IncidentInterventionRepository;
import com.aiops.backend.repository.IncidentRepository;
import com.aiops.backend.repository.TechnicianRepository;
import com.aiops.backend.repository.UserAccountRepository;
import com.aiops.backend.security.AuthTestSupport;
import com.aiops.backend.service.AuthService;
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
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Tests d'intégration de la Phase 9.3 : techniciens, affectation, priorité et filtres
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class TechnicianAndAssignmentIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private IncidentService incidentService;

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
        authService.seedDefaultUsers();
    }

    private Incident createIncident(String title, IncidentSeverity severity, String erpModule) {
        Incident incident = new Incident();
        incident.setTitle(title);
        incident.setSeverity(severity);
        incident.setErpModule(erpModule);
        return incidentService.createIncident(incident, "Responsable IT");
    }

    // ---------- 1. Techniciens actifs & absence de doublons ----------

    @Test
    void getTechniciansReturnsOnlyActiveTechniciansByDefault() throws Exception {
        technicianRepository.save(new Technician("Ancien Tech", "ancien.tech@aiops.local", false));

        mockMvc.perform(get("/api/technicians").with(auth.asManager()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(4))
                .andExpect(jsonPath("$[*].active", everyItem(is(true))));

        mockMvc.perform(get("/api/technicians").with(auth.asManager()).param("includeInactive", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(5));
    }

    @Test
    void seedingDefaultTechniciansMultipleTimesNeverCreatesDuplicates() {
        long initialCount = technicianRepository.count();

        technicianService.seedDefaultTechnicians();
        technicianService.seedDefaultTechnicians();

        assertThat(initialCount).isEqualTo(4);
        assertThat(technicianRepository.count()).isEqualTo(initialCount);
    }

    @Test
    void incidentStatusesRemainStrictlyUnchanged() {
        assertThat(IncidentStatus.values()).containsExactly(
                IncidentStatus.NEW,
                IncidentStatus.IN_PROGRESS,
                IncidentStatus.RESOLVED,
                IncidentStatus.CLOSED
        );
    }

    // ---------- 2. Affectation & réaffectation ----------

    @Test
    void assignIncidentSucceedsKeepsStatusAndRecordsHistory() throws Exception {
        Incident incident = createIncident("Panne imprimante ERP", IncidentSeverity.MEDIUM, "MM");
        Technician technician = technicianRepository.findByActiveTrueOrderByNameAsc().get(0);

        String body = """
                {
                  "technicianId": %d,
                  "performedBy": "Responsable IT",
                  "comment": "Affectation initiale équipe support"
                }
                """.formatted(technician.getId());

        mockMvc.perform(patch("/api/incidents/" + incident.getId() + "/assign")
                        .with(auth.asManager())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("NEW"))
                .andExpect(jsonPath("$.assignedTechnician.id").value(technician.getId()))
                .andExpect(jsonPath("$.assignedTechnician.name").value(technician.getName()))
                .andExpect(jsonPath("$.assignedTechnician.email").value(technician.getEmail()))
                .andExpect(jsonPath("$.assignedAt").isNotEmpty());

        mockMvc.perform(get("/api/incidents/" + incident.getId() + "/history").with(auth.asManager()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].action").value("ASSIGNED"))
                .andExpect(jsonPath("$[0].oldValue").isEmpty())
                .andExpect(jsonPath("$[0].newValue", containsString(technician.getName())))
                .andExpect(jsonPath("$[0].newValue", containsString(technician.getEmail())))
                .andExpect(jsonPath("$[0].performedBy").value("Responsable IT"))
                .andExpect(jsonPath("$[0].comment").value("Affectation initiale équipe support"))
                .andExpect(jsonPath("$[1].action").value("CREATED"));
    }

    @Test
    void reassignIncidentPreservesPreviousTechnicianInHistoryAndAvoidsDuplicates() throws Exception {
        Incident incident = createIncident("Erreur interface SD", IncidentSeverity.HIGH, "SD");
        List<Technician> activeTechnicians = technicianRepository.findByActiveTrueOrderByNameAsc();
        Technician firstTech = activeTechnicians.get(0);
        Technician secondTech = activeTechnicians.get(1);

        // Première affectation
        mockMvc.perform(patch("/api/incidents/" + incident.getId() + "/assign")
                        .with(auth.asManager())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"technicianId": %d, "performedBy": "Responsable IT"}
                                """.formatted(firstTech.getId())))
                .andExpect(status().isOk());

        // Réaffectation vers un second technicien
        mockMvc.perform(patch("/api/incidents/" + incident.getId() + "/assign")
                        .with(auth.asManager())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "technicianId": %d,
                                  "performedBy": "Responsable IT",
                                  "comment": "Escalade niveau 2"
                                }
                                """.formatted(secondTech.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.assignedTechnician.id").value(secondTech.getId()));

        // Nouvel appel vers le même technicien : aucun doublon d'événement
        mockMvc.perform(patch("/api/incidents/" + incident.getId() + "/assign")
                        .with(auth.asManager())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"technicianId": %d, "performedBy": "Responsable IT"}
                                """.formatted(secondTech.getId())))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/incidents/" + incident.getId() + "/history").with(auth.asManager()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].action").value("REASSIGNED"))
                .andExpect(jsonPath("$[0].oldValue", containsString(firstTech.getName())))
                .andExpect(jsonPath("$[0].oldValue", containsString(firstTech.getEmail())))
                .andExpect(jsonPath("$[0].newValue", containsString(secondTech.getName())))
                .andExpect(jsonPath("$[0].newValue", containsString(secondTech.getEmail())))
                .andExpect(jsonPath("$[0].comment").value("Escalade niveau 2"))
                .andExpect(jsonPath("$[1].action").value("ASSIGNED"))
                .andExpect(jsonPath("$[2].action").value("CREATED"));
    }

    @Test
    void assignUnknownIncidentReturns404() throws Exception {
        Technician technician = technicianRepository.findByActiveTrueOrderByNameAsc().get(0);

        mockMvc.perform(patch("/api/incidents/99999/assign")
                        .with(auth.asManager())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"technicianId": %d, "performedBy": "Responsable IT"}
                                """.formatted(technician.getId())))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    void assignUnknownTechnicianReturns404() throws Exception {
        Incident incident = createIncident("Incident sans tech", IncidentSeverity.LOW, "FI");

        mockMvc.perform(patch("/api/incidents/" + incident.getId() + "/assign")
                        .with(auth.asManager())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"technicianId": 99999, "performedBy": "Responsable IT"}
                                """))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));

        Incident reloaded = incidentRepository.findById(incident.getId()).orElseThrow();
        assertThat(reloaded.getAssignedTechnician()).isNull();
    }

    @Test
    void assignInactiveTechnicianIsRejectedWith400() throws Exception {
        Incident incident = createIncident("Incident tech inactif", IncidentSeverity.MEDIUM, "MM");
        Technician inactive = technicianRepository.save(
                new Technician("Tech Désactivé", "desactive@aiops.local", false));

        mockMvc.perform(patch("/api/incidents/" + incident.getId() + "/assign")
                        .with(auth.asManager())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"technicianId": %d, "performedBy": "Responsable IT"}
                                """.formatted(inactive.getId())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message", containsString("inactif")));

        Incident reloaded = incidentRepository.findById(incident.getId()).orElseThrow();
        assertThat(reloaded.getAssignedTechnician()).isNull();
        assertThat(incidentHistoryRepository
                .findByIncidentIdOrderByPerformedAtDescIdDesc(incident.getId()))
                .hasSize(1);
    }

    @Test
    void assignClosedIncidentOrInvalidPayloadIsRejectedWith400() throws Exception {
        Incident incident = createIncident("Incident clôturé", IncidentSeverity.LOW, "FI");
        Technician technician = technicianRepository.findByActiveTrueOrderByNameAsc().get(0);

        // Requête incomplète (technicianId et performedBy manquants)
        mockMvc.perform(patch("/api/incidents/" + incident.getId() + "/assign")
                        .with(auth.asManager())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.technicianId").exists())
                .andExpect(jsonPath("$.errors.performedBy").exists());

        // Incident clôturé -> refus d'affectation
        incidentService.updateIncidentStatus(incident.getId(), IncidentStatus.CLOSED, "Responsable IT", null);

        mockMvc.perform(patch("/api/incidents/" + incident.getId() + "/assign")
                        .with(auth.asManager())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"technicianId": %d, "performedBy": "Responsable IT"}
                                """.formatted(technician.getId())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("clôturé")));
    }

    // ---------- 3. Modification de priorité et historique ----------

    @Test
    void updatePriorityChangesValueAndRecordsHistory() throws Exception {
        Incident incident = createIncident("Priorité à relever", IncidentSeverity.MEDIUM, "MM");

        mockMvc.perform(patch("/api/incidents/" + incident.getId() + "/priority")
                        .with(auth.asManager())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "priority": "CRITICAL",
                                  "performedBy": "Responsable IT",
                                  "comment": "Impact immédiat sur la clôture"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.priority").value("CRITICAL"));

        // Second appel avec la même priorité : aucun doublon d'historique
        mockMvc.perform(patch("/api/incidents/" + incident.getId() + "/priority")
                        .with(auth.asManager())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"priority": "CRITICAL", "performedBy": "Responsable IT"}
                                """))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/incidents/" + incident.getId() + "/history").with(auth.asManager()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].action").value("PRIORITY_CHANGED"))
                .andExpect(jsonPath("$[0].oldValue").value("MEDIUM"))
                .andExpect(jsonPath("$[0].newValue").value("CRITICAL"))
                .andExpect(jsonPath("$[0].performedBy").value("Responsable IT"))
                .andExpect(jsonPath("$[0].comment").value("Impact immédiat sur la clôture"))
                .andExpect(jsonPath("$[1].action").value("CREATED"));
    }

    @Test
    void updatePriorityValidatesInputAndHandles404() throws Exception {
        Incident incident = createIncident("Validation priorité", IncidentSeverity.LOW, "SD");

        // Incident inexistant -> 404
        mockMvc.perform(patch("/api/incidents/99999/priority")
                        .with(auth.asManager())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"priority": "HIGH", "performedBy": "Responsable IT"}
                                """))
                .andExpect(status().isNotFound());

        // Valeur enum invalide -> 400
        mockMvc.perform(patch("/api/incidents/" + incident.getId() + "/priority")
                        .with(auth.asManager())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"priority": "URGENT", "performedBy": "Responsable IT"}
                                """))
                .andExpect(status().isBadRequest());

        // Champs obligatoires manquants -> 400
        mockMvc.perform(patch("/api/incidents/" + incident.getId() + "/priority")
                        .with(auth.asManager())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.priority").exists())
                .andExpect(jsonPath("$.errors.performedBy").exists());
    }

    // ---------- 4. Filtres backend sur GET /api/incidents ----------

    @Test
    void filterIncidentsByIndividualAndCombinedCriteria() throws Exception {
        List<Technician> techs = technicianRepository.findByActiveTrueOrderByNameAsc();
        Technician tech1 = techs.get(0);
        Technician tech2 = techs.get(1);

        // Incident 1 : IN_PROGRESS, CRITICAL, FI, tech1
        Incident inc1 = createIncident("Incident FI critique", IncidentSeverity.HIGH, "FI");
        incidentService.assignIncident(inc1.getId(), tech1.getId(), "Responsable IT", null);
        incidentService.updateIncidentStatus(inc1.getId(), IncidentStatus.IN_PROGRESS, "Tech", null);

        // Incident 2 : NEW, MEDIUM, MM, tech1
        Incident inc2 = createIncident("Incident MM moyen", IncidentSeverity.MEDIUM, "MM");
        incidentService.assignIncident(inc2.getId(), tech1.getId(), "Responsable IT", null);

        // Incident 3 : RESOLVED, HIGH, TRANSVERSAL, tech2
        Incident inc3 = createIncident("Incident CPU transversal", IncidentSeverity.HIGH, "TRANSVERSAL");
        incidentService.assignIncident(inc3.getId(), tech2.getId(), "Responsable IT", null);
        incidentService.updateIncidentStatus(inc3.getId(), IncidentStatus.RESOLVED, "Tech", null);

        // Incident 4 : NEW, LOW, module null (non renseigné), non affecté
        Incident inc4 = createIncident("Incident sans module", IncidentSeverity.LOW, null);

        // Sans filtre : tous les incidents (comportement inchangé)
        mockMvc.perform(get("/api/incidents").with(auth.asManager()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(4));

        // Filtre par statut seul
        mockMvc.perform(get("/api/incidents").with(auth.asManager()).param("status", "NEW"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));

        // Filtre par priorité seule
        mockMvc.perform(get("/api/incidents").with(auth.asManager()).param("priority", IncidentPriority.CRITICAL.name()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(inc1.getId()));

        // Filtre par module ERP (insensible à la casse + NON_DETERMINE incluant null)
        mockMvc.perform(get("/api/incidents").with(auth.asManager()).param("erpModule", "transversal"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(inc3.getId()));

        mockMvc.perform(get("/api/incidents").with(auth.asManager()).param("erpModule", "NON_DETERMINE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(inc4.getId()));

        // Filtre par technicien seul
        mockMvc.perform(get("/api/incidents").with(auth.asManager()).param("technicianId", tech1.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));

        // Combinaison des 4 filtres
        mockMvc.perform(get("/api/incidents")
                        .with(auth.asManager())
                        .param("status", "IN_PROGRESS")
                        .param("priority", "CRITICAL")
                        .param("erpModule", "FI")
                        .param("technicianId", tech1.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(inc1.getId()));

        // Combinaison sans correspondance -> liste vide
        mockMvc.perform(get("/api/incidents")
                        .with(auth.asManager())
                        .param("status", "NEW")
                        .param("technicianId", tech2.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        // Filtre invalide -> 400
        mockMvc.perform(get("/api/incidents").with(auth.asManager()).param("status", "INVALID_STATUS"))
                .andExpect(status().isBadRequest());
    }
}
