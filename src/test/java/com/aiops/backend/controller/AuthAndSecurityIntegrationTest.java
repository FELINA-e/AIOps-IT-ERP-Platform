package com.aiops.backend.controller;

import com.aiops.backend.entity.Incident;
import com.aiops.backend.entity.Technician;
import com.aiops.backend.entity.UserAccount;
import com.aiops.backend.enums.IncidentSeverity;
import com.aiops.backend.enums.UserRole;
import com.aiops.backend.repository.IncidentHistoryRepository;
import com.aiops.backend.repository.IncidentInterventionRepository;
import com.aiops.backend.repository.IncidentRepository;
import com.aiops.backend.repository.TechnicianRepository;
import com.aiops.backend.repository.UserAccountRepository;
import com.aiops.backend.security.AuthTestSupport;
import com.aiops.backend.security.JwtService;
import com.aiops.backend.service.AuthService;
import com.aiops.backend.service.IncidentService;
import com.aiops.backend.service.TechnicianService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

// Tests d'intégration complets de l'Objectif A : authentification BCrypt/JWT, RBAC 3 rôles,
// déconnexion, expiration de session et liaison sécurisée compte <-> Technician.
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuthAndSecurityIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AuthService authService;

    @Autowired
    private TechnicianService technicianService;

    @Autowired
    private IncidentService incidentService;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private AuthTestSupport auth;

    @Autowired
    private UserAccountRepository userAccountRepository;

    @Autowired
    private TechnicianRepository technicianRepository;

    @Autowired
    private IncidentRepository incidentRepository;

    @Autowired
    private IncidentHistoryRepository incidentHistoryRepository;

    @Autowired
    private IncidentInterventionRepository incidentInterventionRepository;

    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    @BeforeEach
    void resetDatabase() {
        assertThat(datasourceUrl).startsWith("jdbc:h2:mem:");
        incidentInterventionRepository.deleteAll();
        incidentHistoryRepository.deleteAll();
        incidentRepository.deleteAll();
        userAccountRepository.deleteAll();
        technicianRepository.deleteAll();
        technicianService.seedDefaultTechnicians();
        authService.seedDefaultUsers();
    }

    @Test
    void seedDefaultUsersIsIdempotentAndStoresBcryptHashesNeverPlaintext() {
        long countBefore = userAccountRepository.count();
        authService.seedDefaultUsers();
        assertThat(userAccountRepository.count()).isEqualTo(countBefore);
        assertThat(countBefore).isEqualTo(6L);

        List<UserAccount> accounts = userAccountRepository.findAll();
        for (UserAccount account : accounts) {
            assertThat(account.getPasswordHash()).startsWith("$2");
            assertThat(account.getPasswordHash()).doesNotContain("test-manager-pass");
            assertThat(account.getPasswordHash()).doesNotContain("test-consultant-pass");
            assertThat(account.getPasswordHash()).doesNotContain("test-tech-pass");
        }
    }

    @Test
    void validLoginSucceedsForAllThreeRolesAndLinksTechnicianProfile() throws Exception {
        // 1. Responsable IT
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email": "responsable@aiops.local", "password": "test-manager-pass"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresAt").isNotEmpty())
                .andExpect(jsonPath("$.user.role").value("RESPONSABLE_IT"))
                .andExpect(jsonPath("$.user.email").value("responsable@aiops.local"))
                .andExpect(jsonPath("$.user.technician").isEmpty())
                .andExpect(jsonPath("$.user.passwordHash").doesNotExist());

        // 2. Consultant ERP
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email": "consultant@aiops.local", "password": "test-consultant-pass"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.user.role").value("CONSULTANT_ERP"))
                .andExpect(jsonPath("$.user.email").value("consultant@aiops.local"));

        // 3. Technicien IT (lié 1-1 au profil Technician)
        Technician tech = technicianRepository.findByActiveTrueOrderByNameAsc().get(0);
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email": "%s", "password": "test-tech-pass"}
                                """.formatted(tech.getEmail())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.user.role").value("TECHNICIEN_IT"))
                .andExpect(jsonPath("$.user.technician.id").value(tech.getId()))
                .andExpect(jsonPath("$.user.technician.email").value(tech.getEmail()));
    }

    @Test
    void invalidCredentialsAndInactiveAccountsReturn401() throws Exception {
        // Mauvais mot de passe
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email": "responsable@aiops.local", "password": "wrong-password"}
                                """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        // Email inexistant
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email": "inconnu@aiops.local", "password": "test-manager-pass"}
                                """))
                .andExpect(status().isUnauthorized());

        // Compte désactivé
        UserAccount consultant = userAccountRepository.findByEmailIgnoreCase("consultant@aiops.local")
                .orElseThrow();
        consultant.setActive(false);
        userAccountRepository.save(consultant);

        try {
            mockMvc.perform(post("/api/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"email": "consultant@aiops.local", "password": "test-consultant-pass"}
                                    """))
                    .andExpect(status().isUnauthorized());
        } finally {
            consultant.setActive(true);
            userAccountRepository.save(consultant);
        }
    }

    @Test
    void unauthenticatedRequestsAreRejectedWith401WhileHealthEndpointsRemainPublic() throws Exception {
        mockMvc.perform(get("/api/health")).andExpect(status().isOk());
        mockMvc.perform(get("/actuator/health")).andExpect(status().isOk());

        mockMvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/incidents")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/dashboard/stats")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/technicians")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/monitoring/odoo")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/incidents/erp")).andExpect(status().isUnauthorized());
    }

    @Test
    void logoutRevokesTokenAndExpiredTokenIsRejectedWith401() throws Exception {
        // Connexion réelle -> obtention du JWT
        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email": "responsable@aiops.local", "password": "test-manager-pass"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode body = objectMapper.readTree(loginResult.getResponse().getContentAsString());
        String token = body.get("token").asText();

        // /api/auth/me valide avant déconnexion
        mockMvc.perform(get("/api/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("responsable@aiops.local"));

        // Déconnexion réelle -> 204
        mockMvc.perform(post("/api/auth/logout")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isNoContent());

        // Réutilisation du même JWT révoqué -> 401
        mockMvc.perform(get("/api/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Session terminée. Veuillez vous reconnecter."));

        // JWT expiré -> 401
        UserAccount manager = userAccountRepository.findByEmailIgnoreCase("responsable@aiops.local")
                .orElseThrow();
        String expiredToken = jwtService.generateToken(manager, Duration.ofSeconds(-10)).token();

        mockMvc.perform(get("/api/incidents")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + expiredToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Votre session a expiré. Veuillez vous reconnecter."));
    }

    @Test
    void roleBasedAccessControlEnforcesPermissionsAcrossAllThreeSpaces() throws Exception {
        List<Technician> techs = technicianRepository.findByActiveTrueOrderByNameAsc();
        Technician tech1 = techs.get(0);
        Technician tech2 = techs.get(1);

        Incident inc = new Incident();
        inc.setTitle("Incident RBAC test");
        inc.setSeverity(IncidentSeverity.HIGH);
        Incident created = incidentService.createIncident(inc, "Amine El Fassi");
        incidentService.assignIncident(created.getId(), tech1.getId(), "Amine El Fassi", null);

        // 1. Technicien ne peut pas accéder aux routes Responsable IT ni Consultant ERP
        mockMvc.perform(get("/api/technicians").with(auth.asTechnician(tech1)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/monitoring/odoo").with(auth.asTechnician(tech1)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/anomalies").with(auth.asTechnician(tech1)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/incidents/erp").with(auth.asTechnician(tech1)))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/incidents").with(auth.asTechnician(tech1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title": "Interdit", "severity": "LOW"}
                                """))
                .andExpect(status().isForbidden());
        mockMvc.perform(patch("/api/incidents/" + created.getId() + "/priority")
                        .with(auth.asTechnician(tech1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"priority": "CRITICAL", "performedBy": "Tech"}
                                """))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/incidents/" + created.getId() + "/erp-qualification")
                        .with(auth.asTechnician(tech1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "erpModule": "MM",
                                  "businessProcess": "Achats",
                                  "businessImpact": "Impact",
                                  "businessCriticality": "HIGH",
                                  "justification": "Test",
                                  "performedBy": "Tech"
                                }
                                """))
                .andExpect(status().isForbidden());

        // 2. Consultant ERP ne peut ni piloter (Responsable IT) ni intervenir (Technicien IT)
        mockMvc.perform(get("/api/technicians").with(auth.asConsultant()))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/monitoring/postgresql").with(auth.asConsultant()))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/incidents/" + created.getId()).with(auth.asConsultant()))
                .andExpect(status().isForbidden());
        mockMvc.perform(patch("/api/incidents/" + created.getId() + "/take-charge")
                        .with(auth.asConsultant())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"technicianId": %d, "performedBy": "Consultant"}
                                """.formatted(tech1.getId())))
                .andExpect(status().isForbidden());

        // 3. Responsable IT ne peut ni exécuter les routes d'intervention technicien ni qualifier ERP
        mockMvc.perform(get("/api/incidents/assigned/me").with(auth.asManager()))
                .andExpect(status().isForbidden());
        mockMvc.perform(patch("/api/incidents/" + created.getId() + "/take-charge")
                        .with(auth.asManager())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"technicianId": %d, "performedBy": "Manager"}
                                """.formatted(tech1.getId())))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/incidents/" + created.getId() + "/erp-qualification")
                        .with(auth.asManager())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "erpModule": "FI",
                                  "businessProcess": "Comptabilité",
                                  "businessImpact": "Impact",
                                  "businessCriticality": "HIGH",
                                  "justification": "Test",
                                  "performedBy": "Manager"
                                }
                                """))
                .andExpect(status().isForbidden());

        // 4. Isolation stricte entre techniciens : tech2 ne peut ni lire ni usurper tech1
        mockMvc.perform(get("/api/incidents/assigned/me").with(auth.asTechnician(tech1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(created.getId()));

        mockMvc.perform(get("/api/incidents/assigned/me").with(auth.asTechnician(tech2)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        // tech2 essaie d'accéder à la file de tech1 -> 403
        mockMvc.perform(get("/api/incidents/assigned/" + tech1.getId()).with(auth.asTechnician(tech2)))
                .andExpect(status().isForbidden());

        // tech2 essaie d'accéder au détail / historique d'un incident de tech1 -> 403
        mockMvc.perform(get("/api/incidents/" + created.getId()).with(auth.asTechnician(tech2)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/incidents/" + created.getId() + "/history").with(auth.asTechnician(tech2)))
                .andExpect(status().isForbidden());

        // tech2 essaie d'usurper technicianId = tech1 dans /take-charge -> 403
        mockMvc.perform(patch("/api/incidents/" + created.getId() + "/take-charge")
                        .with(auth.asTechnician(tech2))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"technicianId": %d, "performedBy": "%s"}
                                """.formatted(tech1.getId(), tech1.getName())))
                .andExpect(status().isForbidden());
    }
}
