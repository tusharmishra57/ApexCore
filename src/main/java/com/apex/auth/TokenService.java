package com.apex.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;

/**
 * High-performance, stateless HMAC-SHA256 token service.
 * Emits standard RFC 7519 JSON Web Tokens (JWT) for low-latency institutional authentication.
 */
@Service
public class TokenService {

    private static final Logger log = LoggerFactory.getLogger(TokenService.class);
    private static final String HMAC_SHA256 = "HmacSHA256";

    private final byte[] secretKeyBytes;
    private final long tokenValiditySeconds;
    private final ObjectMapper objectMapper;

    private static final String HEADER_JSON = "{\"alg\":\"HS256\",\"typ\":\"JWT\"}";
    private static final String HEADER_B64 = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(HEADER_JSON.getBytes(StandardCharsets.UTF_8));

    public TokenService(
            @Value("${apex.auth.secret}") String secret,
            @Value("${apex.auth.token-validity-seconds:86400}") long tokenValiditySeconds,
            ObjectMapper objectMapper
    ) {
        if (secret == null || secret.length() < 32) {
            throw new IllegalArgumentException("apex.auth.secret must contain at least 32 characters");
        }
        this.secretKeyBytes = secret.getBytes(StandardCharsets.UTF_8);
        this.tokenValiditySeconds = tokenValiditySeconds;
        this.objectMapper = objectMapper;
    }

    public record TokenClaims(
            Long userId,
            String username,
            UserRole role,
            String fullName,
            Instant issuedAt,
            Instant expiresAt
    ) {}

    /**
     * Issues a signed JWT for the given user.
     */
    public String generateToken(User user) {
        Instant now = Instant.now();
        Instant exp = now.plusSeconds(tokenValiditySeconds);

        Map<String, Object> payloadMap = Map.of(
                "sub", user.getId().toString(),
                "username", user.getUsername(),
                "role", user.getRole().name(),
                "fullName", user.getFullName(),
                "iat", now.getEpochSecond(),
                "exp", exp.getEpochSecond()
        );

        try {
            String payloadJson = objectMapper.writeValueAsString(payloadMap);
            String payloadB64 = Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));

            String signingInput = HEADER_B64 + "." + payloadB64;
            String signatureB64 = sign(signingInput);

            return signingInput + "." + signatureB64;
        } catch (Exception e) {
            log.error("Failed to generate token for user {}", user.getUsername(), e);
            throw new IllegalStateException("Token generation failed", e);
        }
    }

    /**
     * Validates a JWT string and returns its parsed claims if authentic and unexpired.
     */
    public TokenClaims validateAndParseToken(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }

        String[] parts = token.trim().split("\\.");
        if (parts.length != 3) {
            log.debug("Token does not have 3 parts");
            return null;
        }

        String headerPart = parts[0];
        String payloadPart = parts[1];
        String signaturePart = parts[2];

        // 1. Verify Signature
        String signingInput = headerPart + "." + payloadPart;
        String expectedSignature = sign(signingInput);

        byte[] expectedSigBytes = expectedSignature.getBytes(StandardCharsets.UTF_8);
        byte[] actualSigBytes = signaturePart.getBytes(StandardCharsets.UTF_8);

        if (!MessageDigest.isEqual(expectedSigBytes, actualSigBytes)) {
            log.warn("Invalid JWT signature detected");
            return null;
        }

        // 2. Parse Payload JSON
        try {
            byte[] payloadBytes = Base64.getUrlDecoder().decode(payloadPart);
            JsonNode root = objectMapper.readTree(payloadBytes);

            long expSeconds = root.path("exp").asLong(0);
            Instant expiresAt = Instant.ofEpochSecond(expSeconds);

            if (Instant.now().isAfter(expiresAt)) {
                log.debug("Token expired at {}", expiresAt);
                return null;
            }

            Long userId = Long.valueOf(root.path("sub").asText());
            String username = root.path("username").asText();
            String roleStr = root.path("role").asText("TRADER");
            String fullName = root.path("fullName").asText("");
            long iatSeconds = root.path("iat").asLong(0);

            return new TokenClaims(
                    userId,
                    username,
                    UserRole.valueOf(roleStr),
                    fullName,
                    Instant.ofEpochSecond(iatSeconds),
                    expiresAt
            );
        } catch (Exception e) {
            log.warn("Failed to parse token payload: {}", e.getMessage());
            return null;
        }
    }

    private String sign(String data) {
        try {
            Mac mac = Mac.getInstance(HMAC_SHA256);
            SecretKeySpec secretKeySpec = new SecretKeySpec(secretKeyBytes, HMAC_SHA256);
            mac.init(secretKeySpec);
            byte[] rawHmac = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(rawHmac);
        } catch (Exception e) {
            throw new IllegalStateException("Crypto error signing token", e);
        }
    }
}
