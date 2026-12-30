package com.aiops.backend.controller;

import com.aiops.backend.entity.Incident;
import com.aiops.backend.enums.IncidentPriority;
import com.aiops.backend.enums.IncidentSeverity;
import com.aiops.backend.enums.IncidentStatus;
import com.aiops.backend.repository.IncidentHistoryRepository;
import com.aiops.backend.repository.IncidentInterventionRepository;
import com.aiops.backend.repository.IncidentRepository;
import com.aiops.backend.security.AuthTestSupport;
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

// Tests d'intégration de l'API incidents (base H2 isolée, scheduler désactivé)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class IncidentApiIntegrationTest {

    // Clés JSON d'origine consommées par React (ne jamais supprimer ni renommer)
    private static final List<String> CORE_INCIDENT_JSON_KEYS = List.of(
            "id", "title", "description", "severity", "priority", "status",
            "affectedService", "detectedAt", "resolvedAt",
            "erpModule", "businessProcess", "businessImpact"
    );

    // Clés JSON complètes de Incident (enrichies en phases 9.3, 9.4, 9.5 et 11)
    private static final List<String> INCIDENT_JSON_KEYS = List.of(
            "id", "title", "description", "severity", "priority", "status",
            "affectedService", "anomalyType", "detectedAt", "resolvedAt",
            "erpModule", "businessProcess", "businessImpact",
            "assignedTechnician", "assignedAt",
            "takenInChargeAt", "diagnosis", "actionsTaken", "resolutionReport",
            "businessCriticality", "erpQualificationJustification",
            "erpQualifiedAt", "erpQualifiedBy"
    );

    @Autowired
    private MockMvc mockMvc;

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
        // Garde-fou : ne jamais nettoyer une base autre que la base H2 de test
        assertThat(datasourceUrl).startsWith("jdbc:h2:mem:");
        incidentInterventionRepository.deleteAll();
        incidentHistoryRepository.deleteAll();
        incidentRepository.deleteAll();
    }

    private Incident saveIncident(String title, String erpModule) {
        Incident incident = new Incident();
        incident.setTitle(title);
        incident.setDescription("Incident de test");
        incident.setSeverity(IncidentSeverity.MEDIUM);
        incident.setPriority(IncidentPriority.MEDIUM);
        incident.setStatus(IncidentStatus.NEW);
        incident.setAffectedService("Test Service");
        incident.setDetectedAt(LocalDateTime.now());
        incident.setErpModule(erpModule);
        return incidentRepository.save(incident);
    }

    private Map<String, Object> readMap(MvcResult result) throws Exception {
        return objectMapper.readValue(
                result.getResponse().getContentAsString(),
                new TypeReference<>() {
                });
    }

    // ---------- 1. Incident inexistant -> 404 ----------

    @Test
    void getUnknownIncidentReturns404WithJsonError() throws Exception {
        mockMvc.perform(get("/api/incidents/99999").with(auth.asManager()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.error").value("Not Found"))
                .andExpect(jsonPath("$.message").value(
                        "Incident introuvable avec l'identifiant : 99999"))
                .andExpect(jsonPath("$.path").value("/api/incidents/99999"))
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    void patchStatusOfUnknownIncidentReturns404() throws Exception {
        mockMvc.perform(patch("/api/incidents/99999/status")
                        .with(auth.asManager())
                        .param("status", "RESOLVED"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    void deleteUnknownIncidentReturns404() throws Exception {
        mockMvc.perform(delete("/api/incidents/99999").with(auth.asManager()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }

    // ---------- Requêtes invalides -> 400 ----------

    @Test
    void invalidStatusValueReturns400() throws Exception {
        Incident incident = saveIncident("Statut invalide", "MM");

        mockMvc.perform(patch("/api/incidents/" + incident.getId() + "/status")
                        .with(auth.asManager())
                        .param("status", "UNKNOWN"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    void missingStatusParameterReturns400() throws Exception {
        Incident incident = saveIncident("Statut manquant", "MM");

        mockMvc.perform(patch("/api/incidents/" + incident.getId() + "/status").with(auth.asManager()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(
                        "Paramètre obligatoire manquant : status"));
    }

    @Test
    void nonNumericIdReturns400() throws Exception {
        mockMvc.perform(get("/api/incidents/abc").with(auth.asManager()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
    }

    // ---------- 4. Contexte ERP fourni conservé ----------

    @Test
    void createKeepsExplicitErpContext() throws Exception {
        String body = """
                {
                  "title": "Blocage validation factures",
                  "description": "Les factures ne se valident plus",
                  "severity": "HIGH",
                  "affectedService": "Service inconnu",
                  "erpModule": "FI",
                  "businessProcess": "Clôture mensuelle",
                  "businessImpact": "Retard de la clôture comptable"
                }
                """;

        mockMvc.perform(post("/api/incidents")
                        .with(auth.asManager())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.erpModule").value("FI"))
                .andExpect(jsonPath("$.businessProcess").value("Clôture mensuelle"))
                .andExpect(jsonPath("$.businessImpact").value("Retard de la clôture comptable"))
                .andExpect(jsonPath("$.status").value("NEW"))
                .andExpect(jsonPath("$.priority").value("CRITICAL"));
    }

    @Test
    void createWithoutErpContextStillDeducesItFromService() throws Exception {
        String body = """
                {"title": "Ventes lentes", "severity": "MEDIUM", "affectedService": "Odoo Sales"}
                """;

        mockMvc.perform(post("/api/incidents")
                        .with(auth.asManager())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.erpModule").value("SD"))
                .andExpect(jsonPath("$.businessProcess").value("Gestion des ventes"))
                .andExpect(jsonPath("$.priority").value("MEDIUM"));
    }

    // ---------- 5. Identifiant fourni ignoré ----------

    @Test
    void createIgnoresProvidedIdAndNeverOverwritesExistingIncident() throws Exception {
        Incident existing = saveIncident("Incident existant", "MM");

        String body = """
                {"id": %d, "title": "Nouvel incident", "severity": "LOW"}
                """.formatted(existing.getId());

        MvcResult result = mockMvc.perform(post("/api/incidents")
                        .with(auth.asManager())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();

        Long createdId = ((Number) readMap(result).get("id")).longValue();

        assertThat(createdId).isNotEqualTo(existing.getId());
        assertThat(incidentRepository.count()).isEqualTo(2);
        assertThat(incidentRepository.findById(existing.getId()))
                .get()
                .extracting(Incident::getTitle)
                .isEqualTo("Incident existant");
    }

    // ---------- 6. Validation -> 400 ----------

    @Test
    void createWithoutTitleReturns400() throws Exception {
        mockMvc.perform(post("/api/incidents")
                        .with(auth.asManager())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"severity\": \"HIGH\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.errors.title").exists());

        assertThat(incidentRepository.count()).isZero();
    }

    @Test
    void createWithBlankTitleReturns400() throws Exception {
        mockMvc.perform(post("/api/incidents")
                        .with(auth.asManager())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\": \"   \", \"severity\": \"HIGH\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.title").exists());
    }

    @Test
    void createWithoutSeverityReturns400() throws Exception {
        mockMvc.perform(post("/api/incidents")
                        .with(auth.asManager())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\": \"Sans gravité\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.severity").exists());

        assertThat(incidentRepository.count()).isZero();
    }

    @Test
    void createWithUnknownSeverityReturns400() throws Exception {
        mockMvc.perform(post("/api/incidents")
                        .with(auth.asManager())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\": \"Gravité inconnue\", \"severity\": \"EXTREME\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    void createWithMalformedJsonReturns400() throws Exception {
        mockMvc.perform(post("/api/incidents")
                        .with(auth.asManager())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\": "))
                .andExpect(status().isBadRequest());
    }

    @Test
    void createWithOversizedErpModuleReturns400() throws Exception {
        String tooLongModule = "M".repeat(51);
        String body = """
                {"title": "Module trop long", "severity": "MEDIUM", "erpModule": "%s"}
                """.formatted(tooLongModule);

        mockMvc.perform(post("/api/incidents")
                        .with(auth.asManager())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.erpModule").exists());

        assertThat(incidentRepository.count()).isZero();
    }

    // ---------- 7. Non-régression des endpoints existants ----------

    @Test
    void getAllIncidentsKeepsJsonStructure() throws Exception {
        saveIncident("Incident A", "MM");
        saveIncident("Incident B", null);

        MvcResult result = mockMvc.perform(get("/api/incidents").with(auth.asManager()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andReturn();

        List<Map<String, Object>> incidents = objectMapper.readValue(
                result.getResponse().getContentAsString(),
                new TypeReference<>() {
                });

        for (Map<String, Object> incident : incidents) {
            assertThat(incident.keySet())
                    .containsAll(CORE_INCIDENT_JSON_KEYS)
                    .containsExactlyInAnyOrderElementsOf(INCIDENT_JSON_KEYS);
        }
    }

    @Test
    void getIncidentByIdKeepsJsonStructure() throws Exception {
        Incident incident = saveIncident("Incident détaillé", "SD");

        MvcResult result = mockMvc.perform(get("/api/incidents/" + incident.getId()).with(auth.asManager()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(incident.getId()))
                .andExpect(jsonPath("$.title").value("Incident détaillé"))
                .andExpect(jsonPath("$.erpModule").value("SD"))
                .andReturn();

        assertThat(readMap(result).keySet())
                .containsAll(CORE_INCIDENT_JSON_KEYS)
                .containsExactlyInAnyOrderElementsOf(INCIDENT_JSON_KEYS);
    }

    @Test
    void patchStatusStillWorks() throws Exception {
        Incident incident = saveIncident("À résoudre", "MM");

        mockMvc.perform(patch("/api/incidents/" + incident.getId() + "/status")
                        .with(auth.asManager())
                        .param("status", "RESOLVED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RESOLVED"))
                .andExpect(jsonPath("$.resolvedAt").isNotEmpty());
    }

    @Test
    void deleteStillWorks() throws Exception {
        Incident incident = saveIncident("À supprimer", "MM");

        mockMvc.perform(delete("/api/incidents/" + incident.getId()).with(auth.asManager()))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/incidents/" + incident.getId()).with(auth.asManager()))
                .andExpect(status().isNotFound());
    }

    @Test
    void healthEndpointsStillWork() throws Exception {
        mockMvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));

        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }
}
