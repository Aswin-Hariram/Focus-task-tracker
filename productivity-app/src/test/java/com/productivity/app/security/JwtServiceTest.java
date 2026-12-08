package com.productivity.app.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.productivity.framework.security.JwtService;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

class JwtServiceTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @TempDir
    Path tempDir;

    @Test
    void issuesAndVerifiesValidHs256Jwt() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-06T10:00:00Z"), ZoneOffset.UTC);
        JwtService jwtService = new JwtService(objectMapper, "test-jwt-secret", 3600, tempDir, clock);
        UUID accountId = UUID.randomUUID();

        String token = jwtService.issue(accountId, "Priya Sharma");
        assertThat(token.split("\\.")).hasSize(3);

        JwtService.JwtClaims claims = jwtService.verify(token);
        assertThat(claims).isNotNull();
        assertThat(claims.accountId()).isEqualTo(accountId);
        assertThat(claims.fullName()).isEqualTo("Priya Sharma");
        assertThat(claims.jti()).isNotBlank();
        assertThat(claims.issuedAt()).isEqualTo(Instant.parse("2026-12-06T10:00:00Z"));
        assertThat(claims.expiresAt()).isEqualTo(Instant.parse("2026-12-06T11:00:00Z"));
    }

    @Test
    void rejectsTamperedPayloadOrSignatureAndAlgNone() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-06T10:00:00Z"), ZoneOffset.UTC);
        JwtService jwtService = new JwtService(objectMapper, "test-jwt-secret", 3600, tempDir, clock);
        UUID accountId = UUID.randomUUID();

        String token = jwtService.issue(accountId, "Focus User");
        String[] parts = token.split("\\.");

        String forgedPayload = Base64.getUrlEncoder().withoutPadding().encodeToString(
                ("{\"iss\":\"focus\",\"sub\":\"" + UUID.randomUUID() + "\",\"jti\":\"x\",\"iat\":1796551200,\"exp\":1796554800}")
                        .getBytes(StandardCharsets.UTF_8));
        assertThat(jwtService.verify(parts[0] + "." + forgedPayload + "." + parts[2])).isNull();

        String tamperedSig = parts[2].substring(0, parts[2].length() - 1) + (parts[2].endsWith("A") ? "B" : "A");
        assertThat(jwtService.verify(parts[0] + "." + parts[1] + "." + tamperedSig)).isNull();

        assertThat(jwtService.verify(token + "=")).isNull();

        String algNoneHeader = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"alg\":\"none\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        assertThat(jwtService.verify(algNoneHeader + "." + parts[1] + "." + parts[2])).isNull();
        assertThat(jwtService.verify(algNoneHeader + "." + parts[1] + ".")).isNull();
        assertThat(jwtService.verify("not-a-jwt")).isNull();
    }

    @Test
    void rejectsExpiredAndRevokedTokens() {
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-06T10:00:00Z"));
        Clock mutableClock = new Clock() {
            @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { return now.get(); }
        };
        JwtService jwtService = new JwtService(objectMapper, "test-jwt-secret", 60, tempDir, mutableClock);

        String token = jwtService.issue(UUID.randomUUID(), "Focus User");
        assertThat(jwtService.verify(token)).isNotNull();

        jwtService.revoke(token);
        assertThat(jwtService.verify(token)).isNull();

        String secondToken = jwtService.issue(UUID.randomUUID(), "Focus User");
        assertThat(jwtService.verify(secondToken)).isNotNull();

        now.set(Instant.parse("2026-12-06T10:01:00Z"));
        assertThat(jwtService.verify(secondToken)).isNull();
    }

    @Test
    void generatesAndPersistsKeyWhenSecretNotConfigured() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-06T10:00:00Z"), ZoneOffset.UTC);
        JwtService firstInstance = new JwtService(objectMapper, "", 3600, tempDir, clock);
        UUID accountId = UUID.randomUUID();
        String token = firstInstance.issue(accountId, "Desktop User");

        assertThat(Files.isRegularFile(tempDir.resolve("security").resolve("jwt.key"))).isTrue();

        JwtService secondInstance = new JwtService(objectMapper, "", 3600, tempDir, clock);
        JwtService.JwtClaims claims = secondInstance.verify(token);
        assertThat(claims).isNotNull();
        assertThat(claims.accountId()).isEqualTo(accountId);
    }
}
