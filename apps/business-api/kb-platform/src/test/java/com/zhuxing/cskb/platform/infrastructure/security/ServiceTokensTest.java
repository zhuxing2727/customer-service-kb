package com.zhuxing.cskb.platform.infrastructure.security;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ServiceTokensTest {
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-07T10:00:00Z"), ZoneOffset.UTC);

    private HmacServiceTokens tokens(Clock value) {
        return new HmacServiceTokens("test-key-".repeat(8), value, new ObjectMapper());
    }

    @Test
    void verifiesOnlyCorrectAudienceSignatureAndShortWindow() {
        var tokens = tokens(clock);
        String token =
                tokens.issue(
                        "cskb-java",
                        "cskb-worker",
                        Map.of(
                                "tenantId",
                                "1000",
                                "jobId",
                                "9100",
                                "scope",
                                List.of("ingest:control")),
                        Duration.ofSeconds(60));
        assertEquals("9100", tokens.verify(token, "cskb-java").get("jobId"));
        assertThrows(IllegalArgumentException.class, () -> tokens.verify(token, "cskb-ai"));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        tokens(Clock.offset(clock, Duration.ofSeconds(60)))
                                .verify(token, "cskb-java"));
        String altered = token.substring(0, token.lastIndexOf('.') + 1) + "A".repeat(43);
        assertThrows(IllegalArgumentException.class, () -> tokens.verify(altered, "cskb-java"));
    }

    @Test
    void rejectsPrivilegeOverrideMissingTenantAndLongLifetime() {
        var tokens = tokens(clock);
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        tokens.issue(
                                "cskb-java",
                                "cskb-worker",
                                Map.of("iss", "external", "scope", List.of("model:call")),
                                Duration.ofSeconds(60)));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        tokens.issue(
                                "cskb-java",
                                "cskb-worker",
                                Map.of("scope", List.of("model:call")),
                                Duration.ofSeconds(60)));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        tokens.issue(
                                "cskb-java",
                                "cskb-worker",
                                Map.of("tenantId", "1000", "scope", List.of("model:call")),
                                Duration.ofSeconds(61)));
    }
}
