package com.aiops.backend.controller;

import com.aiops.backend.entity.Incident;
import com.aiops.backend.entity.IncidentHistory;
import com.aiops.backend.enums.HistoryAction;
import com.aiops.backend.enums.IncidentPriority;
import com.aiops.backend.enums.IncidentSeverity;
import com.aiops.backend.enums.IncidentStatus;
import com.aiops.backend.repository.IncidentHistoryRepository;
import com.aiops.backend.repository.IncidentInterventionRepository;
import com.aiops.backend.repository.IncidentRepository;
import com.aiops.backend.security.AuthTestSupport;
import com.aiops.backend.service.IncidentHistoryService;
import com.aiops.backend.service.IncidentService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

// Tests d'intégration de l'historique et de la traçabilité des incidents
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class IncidentHistoryIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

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

    @Autowired
    private ObjectMapper objectMapper;

    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    @BeforeEach
    void cleanIsolatedDatabase() {
        assertThat(datasourceUrl).startsWith("jdbc:h2:mem:");
        incidentInterventionRepository.deleteAll();
        incidentHistoryRepository.deleteAll();
        incidentRepository.deleteAll();
    }

    private Long createIncidentViaApi(String title, String performedBy) throws Exception {
        String body = """
                {"title": "%s", "severity": "HIGH", "affectedService": "Odoo Sales"}
                """.formatted(title);

        var request = post("/api/incidents")
                .with(auth.asManager())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);

        if (performedBy != null) {
            request.param("performedBy", performedBy);
        }

        MvcResult result = mockMvc.perform(request)
                .andExpect(status().isCreated())
                .andReturn();

        Map<String, Object> created = objectMapper.readValue(
                result.getResponse().getContentAsString(),
                new TypeReference<>() {
                });

        return ((Number) created.get("id")).longValue();
    }

    // ---------- 1. Création et consultation de l'historique ----------

    @Test
    void creatingIncidentRecordsCreatedEventWithAuthorAndTimestamp() throws Exception {
        LocalDateTime before = LocalDateTime.now().minusSeconds(1);
        Long id = createIncidentViaApi("Erreur création commande", "Responsable IT");
        LocalDateTime after = LocalDateTime.now().plusSeconds(1);

        MvcResult result = mockMvc.perform(get("/api/incidents/" + id + "/history").with(auth.asManager()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].incidentId").value(id))
                .andExpect(jsonPath("$[0].action").value("CREATED"))
                .andExpect(jsonPath("$[0].oldValue").isEmpty())
                .andExpect(jsonPath("$[0].newValue").value("NEW"))
                .andExpect(jsonPath("$[0].performedBy").value("Responsable IT"))
                .andExpect(jsonPath("$[0].comment").value("Création manuelle de l'incident"))
                .andExpect(jsonPath("$[0].performedAt").isNotEmpty())
                .andReturn();

        List<Map<String, Object>> history = objectMapper.readValue(
                result.getResponse().getContentAsString(),
                new TypeReference<>() {
                });
        LocalDateTime recordedAt = LocalDateTime.parse(history.get(0).get("performedAt").toString());

        assertThat(recordedAt).isBetween(before, after);
    }

    @Test
    void creatingIncidentWithoutAuthorUsesDefaultManualActor() throws Exception {
        Long id = createIncidentViaApi("Incident sans auteur", null);

        mockMvc.perform(get("/api/incidents/" + id + "/history").with(auth.asManager()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].performedBy").value(IncidentHistoryService.DEFAULT_MANUAL_ACTOR));
    }

    // ---------- 2. Changement de statut, ancienne/nouvelle valeur et tri ----------

    @Test
    void statusChangesRecordOldAndNewValuesSortedMostRecentFirst() throws Exception {
        Long id = createIncidentViaApi("Lenteur facturation", "Responsable IT");

        mockMvc.perform(patch("/api/incidents/" + id + "/status")
                        .with(auth.asManager())
                        .param("status", "IN_PROGRESS")
                        .param("performedBy", "Technicien Alice")
                        .param("comment", "Prise en charge de l'incident"))
                .andExpect(status().isOk());

        mockMvc.perform(patch("/api/incidents/" + id + "/status")
                        .with(auth.asManager())
                        .param("status", "RESOLVED")
                        .param("performedBy", "Technicien Alice")
                        .param("comment", "Service rétabli après redémarrage"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/incidents/" + id + "/history").with(auth.asManager()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                // Entrée la plus récente en premier : IN_PROGRESS -> RESOLVED
                .andExpect(jsonPath("$[0].action").value("STATUS_CHANGED"))
                .andExpect(jsonPath("$[0].oldValue").value("IN_PROGRESS"))
                .andExpect(jsonPath("$[0].newValue").value("RESOLVED"))
                .andExpect(jsonPath("$[0].performedBy").value("Technicien Alice"))
                .andExpect(jsonPath("$[0].comment").value("Service rétabli après redémarrage"))
                // Puis NEW -> IN_PROGRESS
                .andExpect(jsonPath("$[1].action").value("STATUS_CHANGED"))
                .andExpect(jsonPath("$[1].oldValue").value("NEW"))
                .andExpect(jsonPath("$[1].newValue").value("IN_PROGRESS"))
                .andExpect(jsonPath("$[1].performedBy").value("Technicien Alice"))
                .andExpect(jsonPath("$[1].comment").value("Prise en charge de l'incident"))
                // Enfin la création initiale
                .andExpect(jsonPath("$[2].action").value("CREATED"))
                .andExpect(jsonPath("$[2].oldValue").isEmpty())
                .andExpect(jsonPath("$[2].newValue").value("NEW"))
                .andExpect(jsonPath("$[2].performedBy").value("Responsable IT"));
    }

    // ---------- 3. Éviter les doublons d'événements ----------

    @Test
    void repeatingSameStatusDoesNotCreateDuplicateHistoryEntry() throws Exception {
        Long id = createIncidentViaApi("Test doublon statut", "Responsable IT");

        mockMvc.perform(patch("/api/incidents/" + id + "/status")
                        .with(auth.asManager())
                        .param("status", "IN_PROGRESS")
                        .param("performedBy", "Tech 1"))
                .andExpect(status().isOk());

        // Second appel identique : ne doit pas dupliquer l'événement
        mockMvc.perform(patch("/api/incidents/" + id + "/status")
                        .with(auth.asManager())
                        .param("status", "IN_PROGRESS")
                        .param("performedBy", "Tech 1"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/incidents/" + id + "/history").with(auth.asManager()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].action").value("STATUS_CHANGED"))
                .andExpect(jsonPath("$[1].action").value("CREATED"));
    }

    // ---------- 4. Actions automatiques -> auteur SYSTEM sans doublon ----------

    @Test
    void automaticCreationAndResolutionUseSystemActorWithoutDuplicates() throws Exception {
        Incident created = incidentService.createAutomaticIncident(
                "Utilisation CPU élevée",
                "Détection automatique AIOps",
                IncidentSeverity.HIGH,
                "CPU"
        );

        // Un deuxième appel pour le même service actif renvoie l'existant sans nouvel événement
        incidentService.createAutomaticIncident(
                "Utilisation CPU élevée",
                "Détection automatique AIOps",
                IncidentSeverity.HIGH,
                "CPU"
        );

        incidentService.resolveAutomaticIncident("CPU");
        // Un deuxième appel après résolution ne doit pas ajouter de doublon
        incidentService.resolveAutomaticIncident("CPU");

        mockMvc.perform(get("/api/incidents/" + created.getId() + "/history").with(auth.asManager()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].action").value("AUTO_RESOLVED"))
                .andExpect(jsonPath("$[0].oldValue").value("NEW"))
                .andExpect(jsonPath("$[0].newValue").value("RESOLVED"))
                .andExpect(jsonPath("$[0].performedBy").value("SYSTEM"))
                .andExpect(jsonPath("$[1].action").value("CREATED"))
                .andExpect(jsonPath("$[1].oldValue").isEmpty())
                .andExpect(jsonPath("$[1].newValue").value("NEW"))
                .andExpect(jsonPath("$[1].performedBy").value("SYSTEM"));
    }

    // ---------- 5. Suppression : trace durable sans compromettre les relations ----------

    @Test
    void deletingIncidentSucceedsAndKeepsDurableDeletionTrace() throws Exception {
        Long id = createIncidentViaApi("Incident à supprimer", "Responsable IT");

        mockMvc.perform(patch("/api/incidents/" + id + "/status")
                        .with(auth.asManager())
                        .param("status", "IN_PROGRESS")
                        .param("performedBy", "Tech 1"))
                .andExpect(status().isOk());

        mockMvc.perform(delete("/api/incidents/" + id)
                        .with(auth.asManager())
                        .param("performedBy", "Responsable IT")
                        .param("comment", "Doublon confirmé"))
                .andExpect(status().isNoContent());

        // L'incident supprimé répond 404 sur les endpoints publics
        mockMvc.perform(get("/api/incidents/" + id).with(auth.asManager()))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/incidents/" + id + "/history").with(auth.asManager()))
                .andExpect(status().isNotFound());

        // La trace durable est préservée en base par incidentReferenceId
        List<IncidentHistory> durableTrace =
                incidentHistoryRepository.findByIncidentReferenceIdOrderByPerformedAtDescIdDesc(id);

        assertThat(durableTrace).hasSize(3);
        assertThat(durableTrace.get(0).getAction()).isEqualTo(HistoryAction.DELETED);
        assertThat(durableTrace.get(0).getOldValue()).isEqualTo("IN_PROGRESS");
        assertThat(durableTrace.get(0).getNewValue()).isNull();
        assertThat(durableTrace.get(0).getPerformedBy()).isEqualTo("Responsable IT");
        assertThat(durableTrace.get(0).getComment()).isEqualTo("Doublon confirmé");
        assertThat(durableTrace.get(0).getPerformedAt()).isNotNull();
        assertThat(durableTrace).allSatisfy(entry -> assertThat(entry.getIncident()).isNull());
    }

    // ---------- 6. Historique vide si aucune action enregistrée ----------

    @Test
    void existingIncidentWithNoHistoryReturnsEmptyList() throws Exception {
        Incident legacyIncident = new Incident();
        legacyIncident.setTitle("Incident antérieur sans historique");
        legacyIncident.setSeverity(IncidentSeverity.LOW);
        legacyIncident.setPriority(IncidentPriority.LOW);
        legacyIncident.setStatus(IncidentStatus.NEW);
        legacyIncident.setDetectedAt(LocalDateTime.now());
        Incident saved = incidentRepository.save(legacyIncident);

        mockMvc.perform(get("/api/incidents/" + saved.getId() + "/history").with(auth.asManager()))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));
    }

    // ---------- 7. Incident inexistant -> 404 ----------

    @Test
    void historyOfUnknownIncidentReturns404() throws Exception {
        mockMvc.perform(get("/api/incidents/99999/history").with(auth.asManager()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.message").value(
                        "Incident introuvable avec l'identifiant : 99999"))
                .andExpect(jsonPath("$.path").value("/api/incidents/99999/history"));
    }

    // ---------- 8. Validation de l'auteur -> 400 ----------

    @Test
    void oversizedPerformedByReturns400() throws Exception {
        String tooLongActor = "A".repeat(101);

        mockMvc.perform(post("/api/incidents")
                        .with(auth.asManager())
                        .param("performedBy", tooLongActor)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\": \"Auteur trop long\", \"severity\": \"LOW\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));

        assertThat(incidentRepository.count()).isZero();
    }
}
