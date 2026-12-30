package com.aiops.backend.service;

import com.aiops.backend.dto.LoginRequest;
import com.aiops.backend.dto.LoginResponse;
import com.aiops.backend.dto.UserProfileResponse;
import com.aiops.backend.entity.Technician;
import com.aiops.backend.entity.UserAccount;
import com.aiops.backend.enums.UserRole;
import com.aiops.backend.exception.ResourceNotFoundException;
import com.aiops.backend.repository.TechnicianRepository;
import com.aiops.backend.repository.UserAccountRepository;
import com.aiops.backend.security.AuthenticatedUser;
import com.aiops.backend.security.JwtService;
import com.aiops.backend.security.TokenRevocationService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

// Service d'authentification réelle (BCrypt + JWT) et d'initialisation idempotente des comptes
@Service
public class AuthService {

    // Empreintes BCrypt pré-calculées des comptes de démonstration (aucun mot de passe en clair dans le code source).
    // Surchargeables par variables d'environnement AIOPS_DEMO_*_PASSWORD.
    private static final String DEFAULT_MANAGER_HASH =
            "$2a$10$3wkuf/GWMwdEZNsSb7gdX.ib1WfNFeJJ7r/nJwFLaZp/o1M1UqO22";
    private static final String DEFAULT_CONSULTANT_HASH =
            "$2a$10$7DiaXOUaddeoF1hnfaHtw.ldx4dgnd61Qf8Og2Ih74X6ZqoSjAf7y";
    private static final String DEFAULT_TECHNICIAN_HASH =
            "$2a$10$AcUoHjLtVwyZtWD0dOdwa.QLq6/KmiU5o/cCJG3/EoaC4pNBx.3ui";

    private final UserAccountRepository userAccountRepository;
    private final TechnicianRepository technicianRepository;
    private final TechnicianService technicianService;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final TokenRevocationService tokenRevocationService;

    private final String configuredManagerPassword;
    private final String configuredConsultantPassword;
    private final String configuredTechnicianPassword;

    public AuthService(
            UserAccountRepository userAccountRepository,
            TechnicianRepository technicianRepository,
            TechnicianService technicianService,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            TokenRevocationService tokenRevocationService,
            @Value("${aiops.security.demo.manager-password:${AIOPS_DEMO_MANAGER_PASSWORD:}}") String configuredManagerPassword,
            @Value("${aiops.security.demo.consultant-password:${AIOPS_DEMO_CONSULTANT_PASSWORD:}}") String configuredConsultantPassword,
            @Value("${aiops.security.demo.technician-password:${AIOPS_DEMO_TECHNICIAN_PASSWORD:}}") String configuredTechnicianPassword) {

        this.userAccountRepository = userAccountRepository;
        this.technicianRepository = technicianRepository;
        this.technicianService = technicianService;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.tokenRevocationService = tokenRevocationService;
        this.configuredManagerPassword = configuredManagerPassword;
        this.configuredConsultantPassword = configuredConsultantPassword;
        this.configuredTechnicianPassword = configuredTechnicianPassword;
    }

    @Transactional(readOnly = true)
    public LoginResponse login(LoginRequest request) {
        String normalizedEmail = request.email().trim().toLowerCase();

        UserAccount account = userAccountRepository.findByEmailIgnoreCase(normalizedEmail)
                .orElseThrow(() -> new BadCredentialsException("Email ou mot de passe incorrect"));

        if (!account.isActive()) {
            throw new BadCredentialsException("Ce compte utilisateur est désactivé");
        }

        if (!passwordEncoder.matches(request.password(), account.getPasswordHash())) {
            throw new BadCredentialsException("Email ou mot de passe incorrect");
        }

        if (account.getRole() == UserRole.TECHNICIEN_IT
                && (account.getTechnician() == null || !account.getTechnician().isActive())) {
            throw new BadCredentialsException(
                    "Le profil technicien associé à ce compte est manquant ou inactif");
        }

        JwtService.GeneratedToken generated = jwtService.generateToken(account);
        return new LoginResponse(
                generated.token(),
                "Bearer",
                generated.expiresAt(),
                UserProfileResponse.fromEntity(account)
        );
    }

    @Transactional(readOnly = true)
    public UserProfileResponse getCurrentUserProfile(AuthenticatedUser principal) {
        UserAccount account = userAccountRepository.findById(principal.userId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Compte utilisateur introuvable avec l'identifiant : " + principal.userId()));
        return UserProfileResponse.fromEntity(account);
    }

    public void logout(AuthenticatedUser principal) {
        if (principal != null) {
            tokenRevocationService.revoke(principal.tokenId(), principal.expiresAt());
        }
    }

    // Initialise les comptes de démonstration de façon idempotente sans jamais créer de doublons
    @Transactional
    public void seedDefaultUsers() {
        // S'assurer que les profils Technician existent avant de créer les comptes liés
        technicianService.seedDefaultTechnicians();

        createIfAbsent(
                "Amine El Fassi",
                "responsable@aiops.local",
                resolvePasswordHash(configuredManagerPassword, DEFAULT_MANAGER_HASH),
                UserRole.RESPONSABLE_IT,
                null
        );

        createIfAbsent(
                "Laila Benjelloun",
                "consultant@aiops.local",
                resolvePasswordHash(configuredConsultantPassword, DEFAULT_CONSULTANT_HASH),
                UserRole.CONSULTANT_ERP,
                null
        );

        // Lier un compte TECHNICIEN_IT à chaque technicien actif existant par email
        List<Technician> technicians = technicianRepository.findAllByOrderByNameAsc();
        for (Technician tech : technicians) {
            if (userAccountRepository.findByTechnicianId(tech.getId()).isPresent()) {
                continue;
            }
            createIfAbsent(
                    tech.getName(),
                    tech.getEmail(),
                    resolvePasswordHash(configuredTechnicianPassword, DEFAULT_TECHNICIAN_HASH),
                    UserRole.TECHNICIEN_IT,
                    tech
            );
        }
    }

    private String resolvePasswordHash(String configuredRawPassword, String fallbackBcryptHash) {
        if (configuredRawPassword != null && !configuredRawPassword.isBlank()) {
            return passwordEncoder.encode(configuredRawPassword);
        }
        return fallbackBcryptHash;
    }

    private void createIfAbsent(
            String fullName,
            String email,
            String passwordHash,
            UserRole role,
            Technician technician) {

        if (userAccountRepository.existsByEmailIgnoreCase(email)) {
            return;
        }

        UserAccount account = new UserAccount();
        account.setFullName(fullName);
        account.setEmail(email.trim().toLowerCase());
        account.setPasswordHash(passwordHash);
        account.setRole(role);
        account.setActive(technician == null || technician.isActive());
        account.setTechnician(technician);
        account.setCreatedAt(LocalDateTime.now());
        userAccountRepository.save(account);
    }
}
