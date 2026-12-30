package com.aiops.backend.config;

import com.aiops.backend.security.JwtAuthenticationFilter;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

// Configuration Spring Security : authentification JWT stateless, BCrypt et RBAC sur les 3 espaces
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final ObjectMapper objectMapper;

    public SecurityConfig(
            JwtAuthenticationFilter jwtAuthenticationFilter,
            ObjectMapper objectMapper) {

        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
        this.objectMapper = objectMapper;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)
                .cors(Customizer.withDefaults())
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((request, response, authException) -> {
                            Object jwtError = request.getAttribute(JwtAuthenticationFilter.JWT_ERROR_ATTRIBUTE);
                            String message = jwtError instanceof String s && !s.isBlank()
                                    ? s
                                    : "Authentification requise pour accéder à cette ressource";
                            writeJsonError(response, request, HttpStatus.UNAUTHORIZED, message);
                        })
                        .accessDeniedHandler((request, response, accessDeniedException) ->
                                writeJsonError(
                                        response,
                                        request,
                                        HttpStatus.FORBIDDEN,
                                        "Accès refusé : vous ne disposez pas des permissions requises pour cette action"
                                ))
                )
                .authorizeHttpRequests(auth -> auth
                        // Preflight CORS
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()

                        // Endpoints publics d'authentification et de santé / scrape Prometheus
                        .requestMatchers(HttpMethod.POST, "/api/auth/login").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/health").permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/prometheus", "/actuator/info")
                        .permitAll()

                        // Session authentifiée (tous les rôles)
                        .requestMatchers("/api/auth/me", "/api/auth/logout").authenticated()

                        // Supervision, anomalies et gestion des techniciens : Responsable IT uniquement
                        .requestMatchers("/api/monitoring/**").hasRole("RESPONSABLE_IT")
                        .requestMatchers("/api/anomalies/**").hasRole("RESPONSABLE_IT")
                        .requestMatchers("/api/technicians/**").hasRole("RESPONSABLE_IT")

                        // Opérations de pilotage Responsable IT sur les incidents
                        .requestMatchers(HttpMethod.POST, "/api/incidents").hasRole("RESPONSABLE_IT")
                        .requestMatchers(HttpMethod.DELETE, "/api/incidents/*").hasRole("RESPONSABLE_IT")
                        .requestMatchers(HttpMethod.PATCH, "/api/incidents/*/assign").hasRole("RESPONSABLE_IT")
                        .requestMatchers(HttpMethod.PATCH, "/api/incidents/*/priority").hasRole("RESPONSABLE_IT")
                        .requestMatchers(HttpMethod.PATCH, "/api/incidents/*/status").hasRole("RESPONSABLE_IT")

                        // Opérations Technicien IT (identité liée vérifiée également côté contrôleur)
                        .requestMatchers(HttpMethod.GET, "/api/incidents/assigned/me").hasRole("TECHNICIEN_IT")
                        .requestMatchers(HttpMethod.GET, "/api/incidents/assigned/*")
                        .hasAnyRole("TECHNICIEN_IT", "RESPONSABLE_IT")
                        .requestMatchers(HttpMethod.PATCH, "/api/incidents/*/take-charge").hasRole("TECHNICIEN_IT")
                        .requestMatchers(HttpMethod.POST, "/api/incidents/*/interventions").hasRole("TECHNICIEN_IT")
                        .requestMatchers(HttpMethod.PATCH, "/api/incidents/*/resolve").hasRole("TECHNICIEN_IT")

                        // Opérations Consultant ERP
                        .requestMatchers(HttpMethod.POST, "/api/incidents/*/erp-qualification").hasRole("CONSULTANT_ERP")
                        .requestMatchers(HttpMethod.PUT, "/api/incidents/*/erp-qualification").hasRole("CONSULTANT_ERP")
                        .requestMatchers(HttpMethod.GET, "/api/incidents/unqualified", "/api/incidents/erp")
                        .hasAnyRole("CONSULTANT_ERP", "RESPONSABLE_IT")

                        // Lectures partagées entre espaces authentifiés
                        .requestMatchers(HttpMethod.GET, "/api/dashboard/stats")
                        .hasAnyRole("RESPONSABLE_IT", "CONSULTANT_ERP", "TECHNICIEN_IT")
                        .requestMatchers(HttpMethod.GET, "/api/incidents", "/api/incidents/*")
                        .hasAnyRole("RESPONSABLE_IT", "TECHNICIEN_IT", "CONSULTANT_ERP")
                        .requestMatchers(HttpMethod.GET,
                                "/api/incidents/*/history",
                                "/api/incidents/*/interventions",
                                "/api/incidents/*/erp-qualification")
                        .hasAnyRole("RESPONSABLE_IT", "TECHNICIEN_IT", "CONSULTANT_ERP")

                        // Toute autre route exige une authentification
                        .anyRequest().authenticated()
                )
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    private void writeJsonError(
            HttpServletResponse response,
            HttpServletRequest request,
            HttpStatus status,
            String message) throws IOException {

        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", LocalDateTime.now().toString());
        body.put("status", status.value());
        body.put("error", status.getReasonPhrase());
        body.put("message", message);
        body.put("path", request.getRequestURI());

        objectMapper.writeValue(response.getWriter(), body);
    }
}
