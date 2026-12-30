package com.aiops.backend.controller;

import com.aiops.backend.dto.LoginRequest;
import com.aiops.backend.dto.LoginResponse;
import com.aiops.backend.dto.UserProfileResponse;
import com.aiops.backend.security.AuthenticatedUser;
import com.aiops.backend.service.AuthService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    // Connexion par email et mot de passe -> retourne un jeton JWT + profil utilisateur
    @PostMapping("/login")
    public LoginResponse login(@Valid @RequestBody LoginRequest request) {
        return authService.login(request);
    }

    // Retourne le profil de l'utilisateur authentifié (validation de session côté frontend)
    @GetMapping("/me")
    public UserProfileResponse getCurrentUser(@AuthenticationPrincipal AuthenticatedUser user) {
        return authService.getCurrentUserProfile(user);
    }

    // Révoque le jeton JWT courant (déconnexion effective côté serveur)
    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(@AuthenticationPrincipal AuthenticatedUser user) {
        authService.logout(user);
    }
}
