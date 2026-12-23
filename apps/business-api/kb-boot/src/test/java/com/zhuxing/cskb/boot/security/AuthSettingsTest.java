package com.zhuxing.cskb.boot.security;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class AuthSettingsTest {
    private MockEnvironment environment(String name) {
        return new MockEnvironment()
                .withProperty("APP_ENV", name)
                .withProperty("REDIS_HOST", "127.0.0.1")
                .withProperty("REDIS_PORT", "16379")
                .withProperty("REDIS_USERNAME", "fixture")
                .withProperty("REDIS_PASSWORD", "private-fixture");
    }

    @Test
    void cookiesAndNamespacesCannotMixProductionAndLocal() {
        var local = new AuthSettings(environment("local"));
        assertFalse(local.secure);
        assertEquals("cskb_local_session", local.cookieName);
        var managed =
                new AuthSettings(
                        environment("production")
                                .withProperty("CSKB_PUBLIC_ORIGIN", "https://kb.example"));
        assertTrue(managed.secure);
        assertTrue(managed.redisTls);
        assertEquals("__Host-session", managed.cookieName);
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new AuthSettings(
                                environment("local")
                                        .withProperty("SESSION_COOKIE_NAME", "__Host-session")));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new AuthSettings(
                                environment("production")
                                        .withProperty("CSKB_PUBLIC_ORIGIN", "https://kb.example")
                                        .withProperty(
                                                "CSKB_SESSION_NAMESPACE", "cskb:session:local")));
    }

    @Test
    void productionNeedsAnApprovedOriginAndRedisCredentials() {
        assertThrows(
                IllegalArgumentException.class, () -> new AuthSettings(environment("production")));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new AuthSettings(
                                environment("production")
                                        .withProperty("CSKB_PUBLIC_ORIGIN", "http://kb.example")));
        assertThrows(
                IllegalArgumentException.class,
                () -> new AuthSettings(environment("local").withProperty("REDIS_PASSWORD", "")));
        assertFalse(new AuthSettings(environment("local")).toString().contains("private-fixture"));
    }

    @Test
    void sessionSerializerDoesNotEnablePolymorphicTypes() {
        var serializer = new AuthConfiguration().sessionSerializer();
        var value =
                serializer.deserialize(
                        "{\"@class\":\"java.lang.Runtime\",\"value\":\"fixture\"}"
                                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertTrue(value instanceof java.util.Map);
    }
}
