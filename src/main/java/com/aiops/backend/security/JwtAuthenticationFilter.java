package com.aiops.backend.security;

import com.aiops.backend.entity.UserAccount;
import com.aiops.backend.enums.UserRole;
import com.aiops.backend.repository.UserAccountRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

// Filtre extrayant et validant le jeton Bearer JWT à chaque requête HTTP
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    public static final String JWT_ERROR_ATTRIBUTE = "aiops.jwt.error";

    private final JwtService jwtService;
    private final UserAccountRepository userAccountRepository;

    public JwtAuthenticationFilter(
            JwtService jwtService,
            UserAccountRepository userAccountRepository) {

        this.jwtService = jwtService;
        this.userAccountRepository = userAccountRepository;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);

        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            String token = authHeader.substring(7).trim();
            try {
                AuthenticatedUser parsed = jwtService.parseAndValidate(token);

                // Vérifier que le compte (et le profil technicien éventuel) est toujours actif en base
                Optional<UserAccount> accountOpt = userAccountRepository.findById(parsed.userId());
                if (accountOpt.isEmpty() || !accountOpt.get().isActive()) {
                    request.setAttribute(JWT_ERROR_ATTRIBUTE, "Compte utilisateur désactivé ou introuvable");
                } else {
                    UserAccount account = accountOpt.get();
                    if (account.getRole() == UserRole.TECHNICIEN_IT
                            && (account.getTechnician() == null || !account.getTechnician().isActive())) {
                        request.setAttribute(JWT_ERROR_ATTRIBUTE, "Profil technicien associé inactif");
                    } else {
                        AuthenticatedUser principal = new AuthenticatedUser(
                                account.getId(),
                                account.getEmail(),
                                account.getFullName(),
                                account.getRole(),
                                account.getTechnician() != null ? account.getTechnician().getId() : null,
                                parsed.tokenId(),
                                parsed.expiresAt()
                        );

                        UsernamePasswordAuthenticationToken authentication =
                                new UsernamePasswordAuthenticationToken(
                                        principal,
                                        null,
                                        List.of(new SimpleGrantedAuthority("ROLE_" + account.getRole().name()))
                                );
                        authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
                        SecurityContextHolder.getContext().setAuthentication(authentication);
                    }
                }
            } catch (JwtService.InvalidJwtException ex) {
                request.setAttribute(JWT_ERROR_ATTRIBUTE, ex.getMessage());
                SecurityContextHolder.clearContext();
            }
        }

        filterChain.doFilter(request, response);
    }
}
