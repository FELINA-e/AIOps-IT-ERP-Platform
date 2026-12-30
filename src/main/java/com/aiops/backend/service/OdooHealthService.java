package com.aiops.backend.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.time.LocalDateTime;
import java.util.Map;

// Service vérifiant la disponibilité applicative réelle d'Odoo 17 via /web/health
@Service
public class OdooHealthService {

    public static final String SERVICE_NAME = "Odoo 17";

    private static final int CONNECT_TIMEOUT_MS = 3000;
    private static final int READ_TIMEOUT_MS = 5000;

    private final String healthUrl;
    private final boolean enabled;
    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;

    public record OdooHealthStatus(
            String service,
            boolean healthy,
            String status,
            String url,
            Integer httpStatus,
            long responseTimeMs,
            String message,
            LocalDateTime checkedAt
    ) {
    }

    public OdooHealthService(
            @Value("${aiops.odoo.health-url:http://localhost:8070/web/health}") String healthUrl,
            @Value("${aiops.odoo.monitoring.enabled:true}") boolean enabled,
            ObjectMapper objectMapper) {

        this.healthUrl = healthUrl;
        this.enabled = enabled;
        this.objectMapper = objectMapper;

        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(CONNECT_TIMEOUT_MS);
        factory.setReadTimeout(READ_TIMEOUT_MS);
        this.restTemplate = new RestTemplate(factory);
    }

    public boolean isEnabled() {
        return enabled;
    }

    public String getHealthUrl() {
        return healthUrl;
    }

    public OdooHealthStatus checkHealth() {
        long startNanos = System.nanoTime();
        LocalDateTime checkedAt = LocalDateTime.now();

        try {
            ResponseEntity<String> response = restTemplate.getForEntity(healthUrl, String.class);
            long durationMs = elapsedMs(startNanos);
            int code = response.getStatusCode().value();
            String body = response.getBody();

            if (code == 200 && isPassBody(body)) {
                return new OdooHealthStatus(
                        SERVICE_NAME,
                        true,
                        "UP",
                        healthUrl,
                        code,
                        durationMs,
                        "Odoo 17 opérationnel (HTTP 200 - pass)",
                        checkedAt
                );
            }

            return new OdooHealthStatus(
                    SERVICE_NAME,
                    false,
                    "DOWN",
                    healthUrl,
                    code,
                    durationMs,
                    "Réponse applicative anormale d'Odoo 17 (HTTP " + code + ")",
                    checkedAt
            );

        } catch (HttpStatusCodeException ex) {
            long durationMs = elapsedMs(startNanos);
            int code = ex.getStatusCode().value();
            return new OdooHealthStatus(
                    SERVICE_NAME,
                    false,
                    "DOWN",
                    healthUrl,
                    code,
                    durationMs,
                    "Erreur HTTP retournée par Odoo 17 : HTTP " + code,
                    checkedAt
            );
        } catch (ResourceAccessException ex) {
            long durationMs = elapsedMs(startNanos);
            return new OdooHealthStatus(
                    SERVICE_NAME,
                    false,
                    "DOWN",
                    healthUrl,
                    null,
                    durationMs,
                    "Odoo 17 inaccessible ou délai de réponse dépassé (" + healthUrl + ")",
                    checkedAt
            );
        } catch (Exception ex) {
            long durationMs = elapsedMs(startNanos);
            return new OdooHealthStatus(
                    SERVICE_NAME,
                    false,
                    "DOWN",
                    healthUrl,
                    null,
                    durationMs,
                    "Échec de vérification Odoo 17 : " + ex.getMessage(),
                    checkedAt
            );
        }
    }

    private boolean isPassBody(String body) {
        if (body == null || body.isBlank()) {
            return false;
        }
        try {
            Map<String, Object> parsed = objectMapper.readValue(body, new TypeReference<>() {});
            Object statusValue = parsed.get("status");
            return statusValue != null && "pass".equalsIgnoreCase(statusValue.toString().trim());
        } catch (Exception ex) {
            return false;
        }
    }

    private long elapsedMs(long startNanos) {
        return Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
    }
}
