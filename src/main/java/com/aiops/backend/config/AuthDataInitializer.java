package com.aiops.backend.config;

import com.aiops.backend.service.AuthService;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

// Initialise les comptes utilisateurs de démonstration (BCrypt) liés aux techniciens au démarrage
@Component
@Order(2)
public class AuthDataInitializer implements ApplicationRunner {

    private final AuthService authService;

    public AuthDataInitializer(AuthService authService) {
        this.authService = authService;
    }

    @Override
    public void run(ApplicationArguments args) {
        authService.seedDefaultUsers();
    }
}
