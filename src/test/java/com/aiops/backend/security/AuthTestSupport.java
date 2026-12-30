package com.aiops.backend.security;

import com.aiops.backend.entity.Technician;
import com.aiops.backend.entity.UserAccount;
import com.aiops.backend.enums.UserRole;
import com.aiops.backend.repository.UserAccountRepository;
import com.aiops.backend.service.AuthService;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

// Utilitaire de test générant de vrais jetons Bearer JWT signés pour les tests MockMvc
@Component
public class AuthTestSupport {

    private final AuthService authService;
    private final UserAccountRepository userAccountRepository;
    private final JwtService jwtService;

    public AuthTestSupport(
            AuthService authService,
            UserAccountRepository userAccountRepository,
            JwtService jwtService) {

        this.authService = authService;
        this.userAccountRepository = userAccountRepository;
        this.jwtService = jwtService;
    }

    public String tokenForEmail(String email) {
        authService.seedDefaultUsers();
        UserAccount account = userAccountRepository.findByEmailIgnoreCase(email)
                .orElseThrow(() -> new IllegalStateException("Compte introuvable pour test : " + email));
        return jwtService.generateToken(account).token();
    }

    public String managerToken() {
        return tokenForEmail("responsable@aiops.local");
    }

    public String consultantToken() {
        return tokenForEmail("consultant@aiops.local");
    }

    public String technicianToken(Technician technician) {
        authService.seedDefaultUsers();
        UserAccount account = userAccountRepository.findByTechnicianId(technician.getId())
                .orElseThrow(() -> new IllegalStateException(
                        "Aucun compte lié au technicien : " + technician.getEmail()));
        return jwtService.generateToken(account).token();
    }

    public RequestPostProcessor asManager() {
        return bearer(managerToken());
    }

    public RequestPostProcessor asConsultant() {
        return bearer(consultantToken());
    }

    public RequestPostProcessor asTechnician(Technician technician) {
        return bearer(technicianToken(technician));
    }

    public RequestPostProcessor asUser(UserAccount account) {
        return bearer(jwtService.generateToken(account).token());
    }

    public static RequestPostProcessor bearer(String token) {
        return request -> {
            request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + token);
            return request;
        };
    }
}
