package com.aiops.backend.controller;

import com.aiops.backend.entity.Incident;
import com.aiops.backend.enums.IncidentPriority;
import com.aiops.backend.enums.IncidentSeverity;
import com.aiops.backend.repository.IncidentHistoryRepository;
import com.aiops.backend.repository.IncidentInterventionRepository;
import com.aiops.backend.repository.IncidentRepository;
import com.aiops.backend.security.AuthTestSupport;
import com.aiops.backend.service.IncidentService;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

// Tests d'intégration de la Phase 9.5 : qualification ERP et contextualisation métier
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ErpQualificationIntegrationTest {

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

    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    @BeforeEach
    void cleanIsolatedDatabase() {
        assertThat(datasourceUrl).startsWith("jdbc:h2:mem:");
        incidentInterventionRepository.deleteAll();
        incidentHistoryRepository.deleteAll();
        incidentRepository.deleteAll();
    }

    private Incident createManualIncident(String title, IncidentSeverity severity, String affectedService) {
        Incident incident = new Incident();
        incident.setTitle(title);
        incident.setSeverity(severity);
        incident.setAffectedService(affectedService);
        return incidentService.createIncident(incident, "Responsable IT");
    }

    // ---------- 1, 3, 12, 13. Qualification initiale, consultation, sévérité & priorité préservées ----------

    @Test
    void qualifyIncidentSucceedsAndNeverAltersSeverityOrPriorityImplicitly() throws Exception {
        // Incident sans contexte ERP initial (severity=HIGH, affectedService=null -> priority=HIGH)
        Incident incident = createManualIncident("Erreur écriture comptable", IncidentSeverity.HIGH, null);
        assertThat(incident.getErpModule()).isNull();
        assertThat(incident.getSeverity()).isEqualTo(IncidentSeverity.HIGH);
        assertThat(incident.getPriority()).isEqualTo(IncidentPriority.HIGH);

        // Consultation avant qualification : incident sans contexte ERP reste consultable
        mockMvc.perform(get("/api/incidents/" + incident.getId() + "/erp-qualification").with(auth.asConsultant()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.incidentId").value(incident.getId()))
                .andExpect(jsonPath("$.qualified").value(false))
                .andExpect(jsonPath("$.erpModule").isEmpty());

        // Qualification initiale en module FI avec criticité CRITICAL
        String body = """
                {
                  "erpModule": "FI",
                  "businessProcess": "Clôture comptable mensuelle",
                  "businessImpact": "Blocage de la validation des écritures et retard de clôture",
                  "businessCriticality": "CRITICAL",
                  "justification": "Confirmé après analyse des journaux comptables FI",
                  "performedBy": "Consultant ERP Amal"
                }
                """;

        mockMvc.perform(post("/api/incidents/" + incident.getId() + "/erp-qualification")
                        .with(auth.asConsultant())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.incidentId").value(incident.getId()))
                .andExpect(jsonPath("$.erpModule").value("FI"))
                .andExpect(jsonPath("$.businessProcess").value("Clôture comptable mensuelle"))
                .andExpect(jsonPath("$.businessImpact")
                        .value("Blocage de la validation des écritures et retard de clôture"))
                .andExpect(jsonPath("$.businessCriticality").value("CRITICAL"))
                .andExpect(jsonPath("$.justification")
                        .value("Confirmé après analyse des journaux comptables FI"))
                .andExpect(jsonPath("$.qualifiedBy").value("Consultant ERP Amal"))
                .andExpect(jsonPath("$.qualifiedAt").isNotEmpty())
                .andExpect(jsonPath("$.qualified").value(true))
                // La sévérité technique et la priorité opérationnelle restent strictement inchangées
                .andExpect(jsonPath("$.severity").value("HIGH"))
                .andExpect(jsonPath("$.priority").value("HIGH"));

        // Consultation après qualification
        mockMvc.perform(get("/api/incidents/" + incident.getId() + "/erp-qualification").with(auth.asConsultant()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.qualified").value(true))
                .andExpect(jsonPath("$.erpModule").value("FI"))
                .andExpect(jsonPath("$.businessCriticality").value("CRITICAL"));

        // Vérification en base : severity et priority inchangées
        Incident reloaded = incidentRepository.findById(incident.getId()).orElseThrow();
        assertThat(reloaded.getSeverity()).isEqualTo(IncidentSeverity.HIGH);
        assertThat(reloaded.getPriority()).isEqualTo(IncidentPriority.HIGH);

        // Un second POST sur un incident déjà qualifié est refusé (409) : utiliser PUT pour modifier
        mockMvc.perform(post("/api/incidents/" + incident.getId() + "/erp-qualification")
                        .with(auth.asConsultant())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isConflict());
    }

    // ---------- 2, 10, 11. Modification, historique détaillé et absence de doublon ----------

    @Test
    void updateQualificationLogsOldAndNewContextAndSkipsDuplicateWhenUnchanged() throws Exception {
        Incident incident = createManualIncident("Lenteur traitement commandes", IncidentSeverity.MEDIUM, null);

        // Qualification initiale via POST
        mockMvc.perform(post("/api/incidents/" + incident.getId() + "/erp-qualification")
                        .with(auth.asConsultant())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "erpModule": "MM",
                                  "businessProcess": "Gestion des achats",
                                  "businessImpact": "Ralentissement création bons de commande",
                                  "businessCriticality": "MEDIUM",
                                  "justification": "Première analyse sur le flux achats",
                                  "performedBy": "Consultant ERP 1"
                                }
                                """))
                .andExpect(status().isCreated());

        // Modification de la qualification via PUT
        String updatedPayload = """
                {
                  "erpModule": "SD",
                  "businessProcess": "Traitement des commandes clients",
                  "businessImpact": "Retard d'expédition sur 45 commandes clients",
                  "businessCriticality": "HIGH",
                  "justification": "Impact finalement localisé sur le module ventes SD",
                  "performedBy": "Consultant ERP 2"
                }
                """;

        mockMvc.perform(put("/api/incidents/" + incident.getId() + "/erp-qualification")
                        .with(auth.asConsultant())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updatedPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.erpModule").value("SD"))
                .andExpect(jsonPath("$.businessProcess").value("Traitement des commandes clients"))
                .andExpect(jsonPath("$.businessCriticality").value("HIGH"))
                .andExpect(jsonPath("$.qualifiedBy").value("Consultant ERP 2"))
                .andExpect(jsonPath("$.severity").value("MEDIUM"))
                .andExpect(jsonPath("$.priority").value("MEDIUM"));

        // Second PUT strictement identique -> ne doit créer aucun doublon d'historique
        mockMvc.perform(put("/api/incidents/" + incident.getId() + "/erp-qualification")
                        .with(auth.asConsultant())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updatedPayload))
                .andExpect(status().isOk());

        // Historique : CREATED + ERP_QUALIFIED + ERP_QUALIFICATION_UPDATED (3 entrées seulement)
        mockMvc.perform(get("/api/incidents/" + incident.getId() + "/history").with(auth.asConsultant()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                // Plus récent : modification
                .andExpect(jsonPath("$[0].action").value("ERP_QUALIFICATION_UPDATED"))
                .andExpect(jsonPath("$[0].oldValue", containsString("module=MM")))
                .andExpect(jsonPath("$[0].oldValue", containsString("Gestion des achats")))
                .andExpect(jsonPath("$[0].newValue", containsString("module=SD")))
                .andExpect(jsonPath("$[0].newValue", containsString("Traitement des commandes clients")))
                .andExpect(jsonPath("$[0].comment", containsString("SD")))
                .andExpect(jsonPath("$[0].comment", containsString("Traitement des commandes clients")))
                .andExpect(jsonPath("$[0].comment",
                        containsString("Impact finalement localisé sur le module ventes SD")))
                .andExpect(jsonPath("$[0].performedBy").value("Consultant ERP 2"))
                .andExpect(jsonPath("$[0].performedAt").isNotEmpty())
                // Puis qualification initiale
                .andExpect(jsonPath("$[1].action").value("ERP_QUALIFIED"))
                .andExpect(jsonPath("$[1].newValue", containsString("module=MM")))
                .andExpect(jsonPath("$[1].performedBy").value("Consultant ERP 1"))
                // Enfin création
                .andExpect(jsonPath("$[2].action").value("CREATED"));
    }

    // ---------- 7. Qualification des 4 modules MM, SD, FI, TRANSVERSAL + cohérence AIOps ----------

    @Test
    void qualifyAllSupportedModulesAndAutomaticAiopsIncident() throws Exception {
        record CaseData(String module, String process) {
        }

        List<CaseData> cases = List.of(
                new CaseData("mm", "Approvisionnement stocks"),
                new CaseData("SD", "Facturation ventes"),
                new CaseData("fi", "Trésorerie et rapprochement"),
                new CaseData("TRANSVERSAL", "Performance plateforme ERP")
        );

        for (CaseData c : cases) {
            Incident inc = createManualIncident("Incident " + c.module(), IncidentSeverity.LOW, null);

            mockMvc.perform(post("/api/incidents/" + inc.getId() + "/erp-qualification")
                            .with(auth.asConsultant())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "erpModule": "%s",
                                      "businessProcess": "%s",
                                      "businessImpact": "Impact vérifié sur le périmètre",
                                      "businessCriticality": "MEDIUM",
                                      "justification": "Qualification validée par le consultant",
                                      "performedBy": "Consultant ERP"
                                    }
                                    """.formatted(c.module(), c.process())))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.erpModule").value(c.module().toUpperCase()))
                    .andExpect(jsonPath("$.businessProcess").value(c.process()))
                    .andExpect(jsonPath("$.qualified").value(true));
        }

        // Cohérence avec un incident créé automatiquement par AIOps (pré-enrichi TRANSVERSAL)
        Incident autoIncident = incidentService.createAutomaticIncident(
                "Utilisation CPU élevée", "Anomalie CPU", IncidentSeverity.HIGH, "CPU");
        assertThat(autoIncident.getErpModule()).isEqualTo("TRANSVERSAL");
        assertThat(autoIncident.getErpQualifiedAt()).isNull();

        // Le consultant peut qualifier cet incident AIOps en précisant le processus et la criticité
        mockMvc.perform(put("/api/incidents/" + autoIncident.getId() + "/erp-qualification")
                        .with(auth.asConsultant())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "erpModule": "TRANSVERSAL",
                                  "businessProcess": "Batch de nuit multi-modules",
                                  "businessImpact": "Ralentissement global MM/SD/FI durant le batch",
                                  "businessCriticality": "HIGH",
                                  "justification": "Corrélation confirmée avec le pic CPU nocturne",
                                  "performedBy": "Consultant ERP"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.qualified").value(true))
                .andExpect(jsonPath("$.businessProcess").value("Batch de nuit multi-modules"))
                .andExpect(jsonPath("$.severity").value("HIGH"))
                .andExpect(jsonPath("$.priority").value("HIGH"));

        // L'historique conserve l'ancien contexte pré-rempli automatiquement par AIOps
        mockMvc.perform(get("/api/incidents/" + autoIncident.getId() + "/history").with(auth.asConsultant()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].action").value("ERP_QUALIFIED"))
                .andExpect(jsonPath("$[0].oldValue", containsString("Performance du système ERP")))
                .andExpect(jsonPath("$[0].newValue", containsString("Batch de nuit multi-modules")));
    }

    // ---------- 4, 5, 6. Validations : 404, module invalide 400, champs obligatoires 400 ----------

    @Test
    void qualificationValidationsReturn404And400Appropriately() throws Exception {
        String validBody = """
                {
                  "erpModule": "MM",
                  "businessProcess": "Gestion des achats",
                  "businessImpact": "Blocage achats",
                  "businessCriticality": "HIGH",
                  "justification": "Justification valide",
                  "performedBy": "Consultant ERP"
                }
                """;

        // 4. Incident inexistant -> 404 sur GET, POST et PUT
        mockMvc.perform(get("/api/incidents/99999/erp-qualification").with(auth.asConsultant()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
        mockMvc.perform(post("/api/incidents/99999/erp-qualification")
                        .with(auth.asConsultant())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isNotFound());
        mockMvc.perform(put("/api/incidents/99999/erp-qualification")
                        .with(auth.asConsultant())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isNotFound());

        Incident incident = createManualIncident("Test validations ERP", IncidentSeverity.MEDIUM, null);

        // 5. Module ERP invalide -> 400
        mockMvc.perform(post("/api/incidents/" + incident.getId() + "/erp-qualification")
                        .with(auth.asConsultant())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "erpModule": "HR_INCONNU",
                                  "businessProcess": "Paie",
                                  "businessImpact": "Retard paie",
                                  "businessCriticality": "HIGH",
                                  "justification": "Test module invalide",
                                  "performedBy": "Consultant ERP"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("Module ERP invalide")));

        // 6a. Champs métier obligatoires manquants -> 400
        mockMvc.perform(post("/api/incidents/" + incident.getId() + "/erp-qualification")
                        .with(auth.asConsultant())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.erpModule").exists())
                .andExpect(jsonPath("$.errors.businessImpact").exists())
                .andExpect(jsonPath("$.errors.businessCriticality").exists())
                .andExpect(jsonPath("$.errors.justification").exists())
                .andExpect(jsonPath("$.errors.performedBy").exists());

        // 6b. Processus métier obligatoire pour MM/SD/FI/TRANSVERSAL -> 400 si absent
        mockMvc.perform(post("/api/incidents/" + incident.getId() + "/erp-qualification")
                        .with(auth.asConsultant())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "erpModule": "FI",
                                  "businessProcess": "   ",
                                  "businessImpact": "Impact comptable",
                                  "businessCriticality": "HIGH",
                                  "justification": "Sans processus",
                                  "performedBy": "Consultant ERP"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("processus métier est obligatoire")));

        // 6c. Criticité métier invalide -> 400
        mockMvc.perform(post("/api/incidents/" + incident.getId() + "/erp-qualification")
                        .with(auth.asConsultant())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "erpModule": "FI",
                                  "businessProcess": "Comptabilité",
                                  "businessImpact": "Impact comptable",
                                  "businessCriticality": "EXTREME",
                                  "justification": "Criticité inconnue",
                                  "performedBy": "Consultant ERP"
                                }
                                """))
                .andExpect(status().isBadRequest());

        // 6d. NON_DETERMINE autorise l'absence de processus métier mais exige impact + justification
        mockMvc.perform(post("/api/incidents/" + incident.getId() + "/erp-qualification")
                        .with(auth.asConsultant())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "erpModule": "NON_DETERMINE",
                                  "businessImpact": "En cours d'évaluation fonctionnelle",
                                  "businessCriticality": "LOW",
                                  "justification": "Informations métier insuffisantes à ce stade",
                                  "performedBy": "Consultant ERP"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.erpModule").value("NON_DETERMINE"))
                .andExpect(jsonPath("$.qualified").value(false));
    }

    // ---------- 8 & 9. Consultation NON_DETERMINE, non qualifiés et filtres module / processus ----------

    @Test
    void consultUnqualifiedNonDetermineAndFilterByModuleAndBusinessProcess() throws Exception {
        // 1. Incident qualifié FI / Clôture comptable
        Incident fiIncident = createManualIncident("Erreur grand livre", IncidentSeverity.HIGH, null);
        mockMvc.perform(post("/api/incidents/" + fiIncident.getId() + "/erp-qualification")
                        .with(auth.asConsultant())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "erpModule": "FI",
                                  "businessProcess": "Clôture comptable",
                                  "businessImpact": "Retard clôture",
                                  "businessCriticality": "CRITICAL",
                                  "justification": "Confirmé FI",
                                  "performedBy": "Consultant FI"
                                }
                                """))
                .andExpect(status().isCreated());

        // 2. Incident qualifié MM / Gestion des achats
        Incident mmIncident = createManualIncident("Erreur commande fournisseur", IncidentSeverity.MEDIUM, null);
        mockMvc.perform(post("/api/incidents/" + mmIncident.getId() + "/erp-qualification")
                        .with(auth.asConsultant())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "erpModule": "MM",
                                  "businessProcess": "Gestion des achats",
                                  "businessImpact": "Retard approvisionnement",
                                  "businessCriticality": "MEDIUM",
                                  "justification": "Confirmé MM",
                                  "performedBy": "Consultant MM"
                                }
                                """))
                .andExpect(status().isCreated());

        // 3. Incident sans contexte ERP (erpModule = null, non qualifié)
        Incident nullModuleIncident = createManualIncident("Alerte générique", IncidentSeverity.LOW, null);

        // 4. Incident avec service inconnu (erpModule = NON_DETERMINE, non qualifié)
        Incident undeterminedIncident = createManualIncident(
                "Erreur connecteur tiers", IncidentSeverity.MEDIUM, "Connecteur Externe");

        // 5. Incident automatique AIOps (TRANSVERSAL pré-rempli, mais pas encore qualifié par un consultant)
        Incident autoTransversal = incidentService.createAutomaticIncident(
                "CPU élevé", "Anomalie", IncidentSeverity.HIGH, "CPU");

        // Consultation des incidents non encore qualifiés (3 : null, NON_DETERMINE, autoTransversal)
        mockMvc.perform(get("/api/incidents/unqualified").with(auth.asConsultant()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3));

        // Consultation des incidents NON_DETERMINE (2 : null + NON_DETERMINE)
        mockMvc.perform(get("/api/incidents/erp").with(auth.asConsultant()).param("erpModule", "NON_DETERMINE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));

        // Filtrage par module ERP (FI) et processus métier (recherche insensible à la casse)
        mockMvc.perform(get("/api/incidents/erp")
                        .with(auth.asConsultant())
                        .param("erpModule", "FI")
                        .param("businessProcess", "clôture"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(fiIncident.getId()))
                .andExpect(jsonPath("$[0].qualified").value(true));

        // Filtrage par processus métier seul sur GET /api/incidents/erp et GET /api/incidents
        mockMvc.perform(get("/api/incidents/erp").with(auth.asConsultant()).param("businessProcess", "achats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(mmIncident.getId()));

        mockMvc.perform(get("/api/incidents")
                        .with(auth.asConsultant())
                        .param("businessProcess", "achats")
                        .param("qualified", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(mmIncident.getId()));

        // Filtrage GET /api/incidents?qualified=false cohérent avec /unqualified
        mockMvc.perform(get("/api/incidents").with(auth.asConsultant()).param("qualified", "false"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3));

        // Filtre par module invalide -> 400 sur /erp et sur /api/incidents
        mockMvc.perform(get("/api/incidents/erp").with(auth.asConsultant()).param("erpModule", "INVALIDE"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/incidents").with(auth.asConsultant()).param("erpModule", "INVALIDE"))
                .andExpect(status().isBadRequest());

        assertThat(List.of(nullModuleIncident.getId(), undeterminedIncident.getId(), autoTransversal.getId()))
                .hasSize(3);
    }
}
