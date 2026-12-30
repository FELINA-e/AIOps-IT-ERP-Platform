package com.aiops.backend.controller;

import com.aiops.backend.entity.Incident;
import com.aiops.backend.enums.IncidentPriority;
import com.aiops.backend.enums.IncidentSeverity;
import com.aiops.backend.enums.IncidentStatus;
import com.aiops.backend.repository.IncidentHistoryRepository;
import com.aiops.backend.repository.IncidentInterventionRepository;
import com.aiops.backend.repository.IncidentRepository;
import com.aiops.backend.security.AuthTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.aMapWithSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Tests d'intégration des statistiques du dashboard
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class DashboardStatisticsIntegrationTest {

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

    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    @BeforeEach
    void cleanIsolatedDatabase() {
        assertThat(datasourceUrl).startsWith("jdbc:h2:mem:");
        incidentInterventionRepository.deleteAll();
        incidentHistoryRepository.deleteAll();
        incidentRepository.deleteAll();
    }

    private void saveIncident(String erpModule, IncidentStatus status, IncidentPriority priority) {
        Incident incident = new Incident();
        incident.setTitle("Incident " + erpModule);
        incident.setSeverity(IncidentSeverity.MEDIUM);
        incident.setPriority(priority);
        incident.setStatus(status);
        incident.setDetectedAt(LocalDateTime.now());
        incident.setErpModule(erpModule);
        incidentRepository.save(incident);
    }

    @Test
    void statisticsIncludeAllErpModulesAndUnsetModules() throws Exception {
        saveIncident("MM", IncidentStatus.NEW, IncidentPriority.LOW);
        saveIncident("MM", IncidentStatus.IN_PROGRESS, IncidentPriority.HIGH);
        saveIncident("SD", IncidentStatus.NEW, IncidentPriority.MEDIUM);
        saveIncident("FI", IncidentStatus.RESOLVED, IncidentPriority.CRITICAL);
        saveIncident("TRANSVERSAL", IncidentStatus.NEW, IncidentPriority.CRITICAL);
        saveIncident("TRANSVERSAL", IncidentStatus.CLOSED, IncidentPriority.HIGH);
        saveIncident("NON_DETERMINE", IncidentStatus.NEW, IncidentPriority.MEDIUM);
        saveIncident(null, IncidentStatus.NEW, IncidentPriority.LOW);
        saveIncident("", IncidentStatus.NEW, IncidentPriority.LOW);

        mockMvc.perform(get("/api/dashboard/stats").with(auth.asManager()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalIncidents").value(9))
                .andExpect(jsonPath("$.incidentsByErpModule", aMapWithSize(5)))
                .andExpect(jsonPath("$.incidentsByErpModule.MM").value(2))
                .andExpect(jsonPath("$.incidentsByErpModule.SD").value(1))
                .andExpect(jsonPath("$.incidentsByErpModule.FI").value(1))
                .andExpect(jsonPath("$.incidentsByErpModule.TRANSVERSAL").value(2))
                // NON_DETERMINE (1) + null (1) + vide (1)
                .andExpect(jsonPath("$.incidentsByErpModule.NON_DETERMINE").value(3));
    }

    @Test
    void existingStatisticKeysArePreserved() throws Exception {
        saveIncident("SD", IncidentStatus.NEW, IncidentPriority.HIGH);
        saveIncident("FI", IncidentStatus.RESOLVED, IncidentPriority.LOW);

        mockMvc.perform(get("/api/dashboard/stats").with(auth.asManager()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", aMapWithSize(4)))
                .andExpect(jsonPath("$.totalIncidents").value(2))
                .andExpect(jsonPath("$.incidentsByStatus.NEW").value(1))
                .andExpect(jsonPath("$.incidentsByStatus.IN_PROGRESS").value(0))
                .andExpect(jsonPath("$.incidentsByStatus.RESOLVED").value(1))
                .andExpect(jsonPath("$.incidentsByStatus.CLOSED").value(0))
                .andExpect(jsonPath("$.incidentsByPriority.LOW").value(1))
                .andExpect(jsonPath("$.incidentsByPriority.MEDIUM").value(0))
                .andExpect(jsonPath("$.incidentsByPriority.HIGH").value(1))
                .andExpect(jsonPath("$.incidentsByPriority.CRITICAL").value(0))
                .andExpect(jsonPath("$.incidentsByErpModule.MM").value(0))
                .andExpect(jsonPath("$.incidentsByErpModule.SD").value(1))
                .andExpect(jsonPath("$.incidentsByErpModule.FI").value(1));
    }

    @Test
    void emptyDatabaseReturnsZeroEverywhere() throws Exception {
        mockMvc.perform(get("/api/dashboard/stats").with(auth.asManager()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalIncidents").value(0))
                .andExpect(jsonPath("$.incidentsByErpModule.TRANSVERSAL").value(0))
                .andExpect(jsonPath("$.incidentsByErpModule.NON_DETERMINE").value(0));
    }
}
