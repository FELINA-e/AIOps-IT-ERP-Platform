package com.aiops.backend.security;

import com.aiops.backend.entity.UserAccount;
import com.aiops.backend.enums.UserRole;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

// Service JWT HS256 (RFC 7519) basé sur JDK Crypto + Jackson (sans dépendance tierce supplémentaire)
@Service
public class JwtService {

    private static final Logger logger = LoggerFactory.getLogger(JwtService.class);
    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder URL_DECODER = Base64.getUrlDecoder();

    private final byte[] signingKey;
    private final Duration defaultExpiration;
    private final ObjectMapper objectMapper;
    private final TokenRevocationService tokenRevocationService;

    public record GeneratedToken(String token, Instant expiresAt, String tokenId) {
    }

    public static class InvalidJwtException extends RuntimeException {
        public InvalidJwtException(String message) {
            super(message);
        }
    }

    public JwtService(
            @Value("${aiops.security.jwt.secret:}") String configuredSecret,
            @Value("${aiops.security.jwt.expiration-minutes:480}") long expirationMinutes,
            ObjectMapper objectMapper,
            TokenRevocationService tokenRevocationService) {

        this.objectMapper = objectMapper;
        this.tokenRevocationService = tokenRevocationService;
        this.defaultExpiration = Duration.ofMinutes(Math.max(1, expirationMinutes));

        if (configuredSecret == null || configuredSecret.isBlank()) {
            // Clé aléatoire 256 bits générée au démarrage : aucun secret en dur dans le dépôt
            byte[] randomKey = new byte[32];
            new SecureRandom().nextBytes(randomKey);
            this.signingKey = randomKey;
            logger.info("JWT signing key generated dynamically (set AIOPS_JWT_SECRET to persist sessions across restarts).");
        } else {
            byte[] raw = configuredSecret.trim().getBytes(StandardCharsets.UTF_8);
            if (raw.length < 32) {
                throw new IllegalStateException(
                        "La clé JWT (aiops.security.jwt.secret) doit contenir au moins 32 octets");
            }
            this.signingKey = raw;
        }
    }

    public GeneratedToken generateToken(UserAccount account) {
        return generateToken(account, defaultExpiration);
    }

    // Surcharge permettant de générer un jeton à durée précise (ex : tests d'expiration)
    public GeneratedToken generateToken(UserAccount account, Duration ttl) {
        Instant now = Instant.now();
        Instant expiresAt = now.plus(ttl);
        String tokenId = UUID.randomUUID().toString();

        Map<String, Object> header = Map.of("alg", "HS256", "typ", "JWT");

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sub", account.getEmail());
        payload.put("uid", account.getId());
        payload.put("name", account.getFullName());
        payload.put("role", account.getRole().name());
        if (account.getTechnician() != null && account.getTechnician().getId() != null) {
            payload.put("tid", account.getTechnician().getId());
        }
        payload.put("jti", tokenId);
        payload.put("iat", now.getEpochSecond());
        payload.put("exp", expiresAt.getEpochSecond());

        try {
            String encodedHeader = URL_ENCODER.encodeToString(
                    objectMapper.writeValueAsBytes(header));
            String encodedPayload = URL_ENCODER.encodeToString(
                    objectMapper.writeValueAsBytes(payload));
            String signingInput = encodedHeader + "." + encodedPayload;
            String encodedSignature = URL_ENCODER.encodeToString(sign(signingInput));
            return new GeneratedToken(signingInput + "." + encodedSignature, expiresAt, tokenId);
        } catch (Exception ex) {
            throw new IllegalStateException("Impossible de générer le jeton JWT", ex);
        }
    }

    public AuthenticatedUser parseAndValidate(String token) {
        if (token == null || token.isBlank()) {
            throw new InvalidJwtException("Jeton d'authentification manquant");
        }

        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            throw new InvalidJwtException("Format de jeton JWT invalide");
        }

        String signingInput = parts[0] + "." + parts[1];
        byte[] expectedSignature = sign(signingInput);
        byte[] providedSignature;
        try {
            providedSignature = URL_DECODER.decode(parts[2]);
        } catch (IllegalArgumentException ex) {
            throw new InvalidJwtException("Signature JWT invalide");
        }

        if (!MessageDigest.isEqual(expectedSignature, providedSignature)) {
            throw new InvalidJwtException("Signature JWT invalide");
        }

        Map<String, Object> claims;
        try {
            byte[] headerBytes = URL_DECODER.decode(parts[0]);
            Map<String, Object> header = objectMapper.readValue(headerBytes, new TypeReference<>() {});
            if (!"HS256".equals(header.get("alg"))) {
                throw new InvalidJwtException("Algorithme JWT non supporté");
            }

            byte[] payloadBytes = URL_DECODER.decode(parts[1]);
            claims = objectMapper.readValue(payloadBytes, new TypeReference<>() {});
        } catch (InvalidJwtException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new InvalidJwtException("Contenu du jeton JWT illisible");
        }

        Object expObj = claims.get("exp");
        if (!(expObj instanceof Number expNumber)) {
            throw new InvalidJwtException("Date d'expiration JWT manquante");
        }

        Instant expiresAt = Instant.ofEpochSecond(expNumber.longValue());
        if (!expiresAt.isAfter(Instant.now())) {
            throw new InvalidJwtException("Votre session a expiré. Veuillez vous reconnecter.");
        }

        String tokenId = asString(claims.get("jti"));
        if (tokenRevocationService.isRevoked(tokenId)) {
            throw new InvalidJwtException("Session terminée. Veuillez vous reconnecter.");
        }

        Long userId = asLong(claims.get("uid"));
        String email = asString(claims.get("sub"));
        String fullName = asString(claims.get("name"));
        String roleName = asString(claims.get("role"));
        Long technicianId = asLong(claims.get("tid"));

        if (userId == null || email == null || fullName == null || roleName == null) {
            throw new InvalidJwtException("Jeton JWT incomplet");
        }

        UserRole role;
        try {
            role = UserRole.valueOf(roleName);
        } catch (IllegalArgumentException ex) {
            throw new InvalidJwtException("Rôle JWT invalide");
        }

        return new AuthenticatedUser(userId, email, fullName, role, technicianId, tokenId, expiresAt);
    }

    private byte[] sign(String input) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(signingKey, HMAC_ALGORITHM));
            return mac.doFinal(input.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ex) {
            throw new IllegalStateException("Erreur de signature HMAC-SHA256", ex);
        }
    }

    private String asString(Object value) {
        return value instanceof String s && !s.isBlank() ? s : null;
    }

    private Long asLong(Object value) {
        return value instanceof Number n ? n.longValue() : null;
    }
}
