package com.aiops.backend.config;

import com.aiops.backend.entity.Incident;
import com.aiops.backend.enums.IncidentPriority;
import com.aiops.backend.enums.IncidentSeverity;
import com.aiops.backend.enums.IncidentStatus;
import com.aiops.backend.repository.IncidentHistoryRepository;
import com.aiops.backend.repository.IncidentRepository;
import com.aiops.backend.security.AuthTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Tests de la configuration CORS pour le frontend React (localhost:5173)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CorsConfigurationTest {

    private static final String FRONTEND_ORIGIN = "http://localhost:5173";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private IncidentRepository incidentRepository;

    @Autowired
    private IncidentHistoryRepository incidentHistoryRepository;

    @Autowired
    private AuthTestSupport auth;

    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    @Test
    void preflightForPatchIsAllowedForFrontend() throws Exception {
        mockMvc.perform(options("/api/incidents/1/status")
                        .header(HttpHeaders.ORIGIN, FRONTEND_ORIGIN)
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "PATCH"))
                .andExpect(status().isOk())
                .andExpect(header().string(
                        HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, FRONTEND_ORIGIN))
                .andExpect(header().string(
                        HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS, containsString("PATCH")));
    }

    @Test
    void existingMethodsAreStillAllowed() throws Exception {
        for (String method : new String[]{"GET", "POST", "PUT", "DELETE"}) {
            mockMvc.perform(options("/api/incidents")
                            .header(HttpHeaders.ORIGIN, FRONTEND_ORIGIN)
                            .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, method))
                    .andExpect(status().isOk())
                    .andExpect(header().string(
                            HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS, containsString(method)));
        }
    }

    @Test
    void actualPatchRequestFromFrontendSucceeds() throws Exception {
        assertThat(datasourceUrl).startsWith("jdbc:h2:mem:");

        Incident incident = new Incident();
        incident.setTitle("CORS PATCH");
        incident.setSeverity(IncidentSeverity.LOW);
        incident.setPriority(IncidentPriority.LOW);
        incident.setStatus(IncidentStatus.NEW);
        incident.setDetectedAt(LocalDateTime.now());
        Incident saved = incidentRepository.save(incident);

        mockMvc.perform(patch("/api/incidents/" + saved.getId() + "/status")
                        .with(auth.asManager())
                        .param("status", "IN_PROGRESS")
                        .header(HttpHeaders.ORIGIN, FRONTEND_ORIGIN))
                .andExpect(status().isOk())
                .andExpect(header().string(
                        HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, FRONTEND_ORIGIN));

        incidentHistoryRepository.deleteAll();
        incidentRepository.delete(saved);
    }

    @Test
    void unknownOriginIsRejected() throws Exception {
        mockMvc.perform(options("/api/incidents/1/status")
                        .header(HttpHeaders.ORIGIN, "http://evil.example.com")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "PATCH"))
                .andExpect(status().isForbidden());
    }
}
