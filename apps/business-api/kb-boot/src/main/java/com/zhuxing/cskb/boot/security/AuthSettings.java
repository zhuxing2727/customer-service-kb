package com.zhuxing.cskb.boot.security;

import java.net.URI;
import java.util.Set;
import org.springframework.core.env.Environment;

public final class AuthSettings {
    public final String origin, cookieName, redisHost, redisUser, redisPassword, namespace;
    public final int redisPort;
    public final boolean secure, redisTls;

    public AuthSettings(Environment env) {
        String environment = env.getProperty("APP_ENV", "local");
        boolean managed = Set.of("production", "staging").contains(environment);
        origin = env.getProperty("CSKB_PUBLIC_ORIGIN", managed ? "" : "http://127.0.0.1:18080");
        URI uri;
        try {
            uri = URI.create(origin);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("PUBLIC_ORIGIN_INVALID");
        }
        if (uri.getHost() == null
                || uri.getRawUserInfo() != null
                || uri.getRawQuery() != null
                || uri.getRawFragment() != null
                || (uri.getRawPath() != null && !uri.getRawPath().isEmpty())
                || !Set.of("http", "https").contains(uri.getScheme())
                || (managed && !uri.getScheme().equals("https")))
            throw new IllegalArgumentException("PUBLIC_ORIGIN_INVALID");
        secure = managed || uri.getScheme().equals("https");
        cookieName =
                env.getProperty(
                        "SESSION_COOKIE_NAME", managed ? "__Host-session" : "cskb_local_session");
        if ((managed && !cookieName.equals("__Host-session"))
                || (!managed && !cookieName.equals("cskb_local_session")))
            throw new IllegalArgumentException("COOKIE_ENVIRONMENT_MISMATCH");
        redisHost = required(env, "REDIS_HOST");
        redisUser = required(env, "REDIS_USERNAME");
        redisPassword = required(env, "REDIS_PASSWORD");
        try {
            redisPort = Integer.parseInt(required(env, "REDIS_PORT"));
            if (redisPort < 1 || redisPort > 65535) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("REDIS_PORT_INVALID");
        }
        redisTls = Boolean.parseBoolean(env.getProperty("REDIS_TLS", managed ? "true" : "false"));
        if (managed && !redisTls) throw new IllegalArgumentException("REDIS_TLS_REQUIRED");
        namespace = env.getProperty("CSKB_SESSION_NAMESPACE", "cskb:session:" + environment);
        if (!namespace.startsWith("cskb:session:" + environment)
                || !namespace.matches("[A-Za-z0-9:_-]{1,120}"))
            throw new IllegalArgumentException("SESSION_NAMESPACE_INVALID");
    }

    private String required(Environment env, String key) {
        String value = env.getProperty(key, "");
        if (value.isBlank()) throw new IllegalArgumentException(key + "_REQUIRED");
        return value;
    }

    @Override
    public String toString() {
        return "AuthSettings[credentials=REDACTED]";
    }
}
