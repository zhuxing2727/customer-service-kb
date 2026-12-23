package com.zhuxing.cskb.boot.bootstrap;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class RuntimeSettingsTest {
    private MockEnvironment production() {
        return new MockEnvironment()
                .withProperty("APP_ENV", "production")
                .withProperty("ID_NODE", "12")
                .withProperty("ID_NODE_ALLOCATION", "deployment-assignment-12")
                .withProperty("ID_NODE_LOCK_DIR", "target/test-node-leases/production")
                .withProperty(
                        "CURSOR_HMAC_KEY",
                        java.util.Base64.getEncoder().encodeToString(new byte[32]));
    }

    @Test
    void productionHasNoImplicitDatabaseCredentialsOrDisabledDatabase() {
        var missing =
                assertThrows(
                        IllegalArgumentException.class, () -> RuntimeSettings.load(production()));
        assertEquals("CSKB_DB_URL_REQUIRED", missing.getMessage());
        assertThrows(
                IllegalArgumentException.class,
                () -> RuntimeSettings.load(production().withProperty("CSKB_DB_ENABLED", "false")));
    }

    @Test
    void productionNeedsAnExplicitNodeAssignmentAndSigningKey() {
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        RuntimeSettings.load(
                                new MockEnvironment().withProperty("APP_ENV", "production")));
        var env = production().withProperty("ID_NODE_ALLOCATION", "");
        assertEquals(
                "ID_NODE_ALLOCATION_REQUIRED",
                assertThrows(IllegalArgumentException.class, () -> RuntimeSettings.load(env))
                        .getMessage());
        assertEquals(
                "CURSOR_HMAC_KEY_REQUIRED",
                assertThrows(
                                IllegalArgumentException.class,
                                () ->
                                        RuntimeSettings.load(
                                                production().withProperty("CURSOR_HMAC_KEY", "")))
                        .getMessage());
    }

    @Test
    void configurationBoundsAndSecretsRemainPrivate() {
        assertThrows(
                IllegalArgumentException.class,
                () -> RuntimeSettings.load(new MockEnvironment().withProperty("ID_NODE", "1024")));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        RuntimeSettings.load(
                                new MockEnvironment().withProperty("PUBLIC_JSON_MAX_BYTES", "0")));
        var settings =
                RuntimeSettings.load(
                        production()
                                .withProperty("CSKB_DB_URL", "jdbc:mysql://db.example/test")
                                .withProperty("CSKB_DB_USER", "runtime")
                                .withProperty("CSKB_DB_PASSWORD", "private-fixture-password"));
        assertFalse(settings.toString().contains("private-fixture-password"));
        assertEquals(12, settings.node());
    }
}
