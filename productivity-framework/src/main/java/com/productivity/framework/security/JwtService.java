package com.productivity.framework.security;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Issues, verifies, and revokes HMAC-SHA256 JSON Web Tokens (RFC 7519) for authenticated workspaces.
 */
@Service
public class JwtService {
    public static final String COOKIE_NAME = "FOCUS_JWT";
    public static final String BEARER_PREFIX = "Bearer ";
    private static final String ISSUER = "focus";
    private static final String ALG = "HS256";
    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final long CLOCK_SKEW_SECONDS = 60L;
    private static final Logger log = LoggerFactory.getLogger(JwtService.class);
    private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder URL_DECODER = Base64.getUrlDecoder();
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final ObjectMapper objectMapper;
    private final byte[] signingKey;
    private final long expirationSeconds;
    private final boolean cookieSecure;
    private final Clock clock;
    private final Map<String, Long> revokedTokens = new ConcurrentHashMap<>();

    @Autowired
    public JwtService(
            ObjectMapper objectMapper,
            @Value("${app.security.jwt.secret:}") String configuredSecret,
            @Value("${app.security.jwt.expiration-seconds:86400}") long expirationSeconds,
            @Value("${app.security.jwt.cookie-secure:${SESSION_COOKIE_SECURE:false}}") boolean cookieSecure,
            @Value("${app.storage.root:./storage}") String storageRoot) {
        this(objectMapper, configuredSecret, expirationSeconds, cookieSecure, Path.of(storageRoot), Clock.systemUTC());
    }

    public JwtService(ObjectMapper objectMapper, String configuredSecret, long expirationSeconds, Path storageRoot, Clock clock) {
        this(objectMapper, configuredSecret, expirationSeconds, false, storageRoot, clock);
    }

    public JwtService(ObjectMapper objectMapper, String configuredSecret, long expirationSeconds, boolean cookieSecure, Path storageRoot, Clock clock) {
        if (expirationSeconds <= 0) {
            throw new IllegalArgumentException("JWT expirationSeconds must be positive");
        }
        this.objectMapper = objectMapper;
        this.expirationSeconds = expirationSeconds;
        this.cookieSecure = cookieSecure;
        this.clock = clock;
        this.signingKey = resolveSigningKey(configuredSecret, storageRoot);
    }

    public long getExpirationSeconds() {
        return expirationSeconds;
    }

    public boolean isCookieSecure() {
        return cookieSecure;
    }

    public String issue(UUID accountId, String fullName) {
        if (accountId == null) {
            throw new IllegalArgumentException("accountId must not be null");
        }
        long now = clock.instant().getEpochSecond();
        long exp = now + expirationSeconds;

        Map<String, Object> header = new LinkedHashMap<>();
        header.put("alg", ALG);
        header.put("typ", "JWT");

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("iss", ISSUER);
        payload.put("sub", accountId.toString());
        if (fullName != null && !fullName.isBlank()) {
            payload.put("name", fullName.strip());
        }
        payload.put("jti", UUID.randomUUID().toString());
        payload.put("iat", now);
        payload.put("exp", exp);

        try {
            String encodedHeader = URL_ENCODER.encodeToString(objectMapper.writeValueAsBytes(header));
            String encodedPayload = URL_ENCODER.encodeToString(objectMapper.writeValueAsBytes(payload));
            String signingInput = encodedHeader + "." + encodedPayload;
            String signature = URL_ENCODER.encodeToString(sign(signingInput));
            return signingInput + "." + signature;
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to serialize JWT", ex);
        }
    }

    public JwtClaims verify(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        String[] parts = token.trim().split("\\.", -1);
        if (parts.length != 3 || parts[0].isEmpty() || parts[1].isEmpty() || parts[2].isEmpty()) {
            return null;
        }

        try {
            Map<String, Object> header = objectMapper.readValue(URL_DECODER.decode(parts[0]), MAP_TYPE);
            if (!ALG.equals(header.get("alg"))) {
                return null;
            }
            Object typ = header.get("typ");
            if (typ != null && !"JWT".equals(typ)) {
                return null;
            }

            byte[] expectedSignature = URL_ENCODER.encode(sign(parts[0] + "." + parts[1]));
            byte[] providedSignature = parts[2].getBytes(StandardCharsets.US_ASCII);
            if (!MessageDigest.isEqual(expectedSignature, providedSignature)) {
                return null;
            }

            Map<String, Object> payload = objectMapper.readValue(URL_DECODER.decode(parts[1]), MAP_TYPE);
            if (!ISSUER.equals(payload.get("iss"))) {
                return null;
            }

            String sub = asString(payload.get("sub"));
            String jti = asString(payload.get("jti"));
            Long iat = asLong(payload.get("iat"));
            Long exp = asLong(payload.get("exp"));
            if (sub == null || jti == null || iat == null || exp == null) {
                return null;
            }

            long now = clock.instant().getEpochSecond();
            if (now >= exp || iat > now + CLOCK_SKEW_SECONDS) {
                return null;
            }
            if (isRevoked(jti, now)) {
                return null;
            }

            UUID accountId = UUID.fromString(sub);
            String name = asString(payload.get("name"));
            return new JwtClaims(accountId, name, jti, Instant.ofEpochSecond(iat), Instant.ofEpochSecond(exp));
        } catch (IllegalArgumentException | IOException ex) {
            return null;
        }
    }

    public void revoke(String token) {
        JwtClaims claims = verify(token);
        if (claims != null) {
            long now = clock.instant().getEpochSecond();
            pruneExpiredRevocations(now);
            revokedTokens.put(claims.jti(), claims.expiresAt().getEpochSecond());
        }
    }

    private boolean isRevoked(String jti, long now) {
        Long exp = revokedTokens.get(jti);
        if (exp == null) {
            return false;
        }
        if (now >= exp) {
            revokedTokens.remove(jti, exp);
            return false;
        }
        return true;
    }

    private void pruneExpiredRevocations(long now) {
        if (revokedTokens.size() > 1000) {
            revokedTokens.entrySet().removeIf(entry -> now >= entry.getValue());
        }
    }

    private byte[] sign(String signingInput) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(signingKey, HMAC_ALGORITHM));
            return mac.doFinal(signingInput.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Failed to sign JWT", ex);
        }
    }

    private static byte[] resolveSigningKey(String configuredSecret, Path storageRoot) {
        if (configuredSecret != null && !configuredSecret.isBlank()) {
            return sha256(configuredSecret.getBytes(StandardCharsets.UTF_8));
        }
        Path keyFile = storageRoot.toAbsolutePath().normalize().resolve("security").resolve("jwt.key");
        try {
            if (Files.isRegularFile(keyFile)) {
                String encoded = Files.readString(keyFile, StandardCharsets.UTF_8).strip();
                byte[] decoded = Base64.getDecoder().decode(encoded);
                if (decoded.length >= 32) {
                    return decoded;
                }
            }
            byte[] generated = new byte[32];
            new SecureRandom().nextBytes(generated);
            Files.createDirectories(keyFile.getParent());
            Files.writeString(keyFile, Base64.getEncoder().encodeToString(generated), StandardCharsets.UTF_8);
            restrictPermissions(keyFile);
            return generated;
        } catch (Exception ex) {
            log.warn("Could not persist JWT signing key at {}: {}. Falling back to ephemeral key.", keyFile, ex.getMessage());
            byte[] ephemeral = new byte[32];
            new SecureRandom().nextBytes(ephemeral);
            return ephemeral;
        }
    }

    private static void restrictPermissions(Path file) {
        try {
            Set<PosixFilePermission> ownerOnly = EnumSet.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE);
            Files.setPosixFilePermissions(file, ownerOnly);
        } catch (UnsupportedOperationException | IOException ignored) {
            // Non-POSIX filesystems do not support POSIX file permissions.
        }
    }

    private static byte[] sha256(byte[] input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(input);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static String asString(Object value) {
        return value instanceof String s && !s.isBlank() ? s : null;
    }

    private static Long asLong(Object value) {
        return value instanceof Number n ? n.longValue() : null;
    }

    public record JwtClaims(UUID accountId, String fullName, String jti, Instant issuedAt, Instant expiresAt) {}
}
