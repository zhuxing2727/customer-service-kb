package com.zhuxing.cskb.boot.bootstrap;

import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Set;
import org.springframework.core.env.Environment;

/** Fixed bounds, environment config, injected secrets, then later tenant policy. */
public final class RuntimeSettings {
    private final int node, publicBodyLimit, internalBodyLimit;
    private final Path nodeDirectory;
    private final byte[] cursorKey;
    private final boolean databaseEnabled;
    private final String databaseUrl, databaseUser, databasePassword;

    private RuntimeSettings(
            int node,
            Path nodeDirectory,
            byte[] cursorKey,
            int publicBodyLimit,
            int internalBodyLimit,
            boolean enabled,
            String url,
            String user,
            String password) {
        this.node = node;
        this.nodeDirectory = nodeDirectory;
        this.cursorKey = cursorKey.clone();
        this.publicBodyLimit = publicBodyLimit;
        this.internalBodyLimit = internalBodyLimit;
        this.databaseEnabled = enabled;
        this.databaseUrl = url;
        this.databaseUser = user;
        this.databasePassword = password;
    }

    static RuntimeSettings load(Environment env) {
        String environment = env.getProperty("APP_ENV", "local");
        if (!Set.of("local", "test", "staging", "production").contains(environment))
            throw new IllegalArgumentException("INVALID_APP_ENV");
        boolean managed = Set.of("staging", "production").contains(environment);
        String nodeText = env.getProperty("ID_NODE", "");
        if (managed && nodeText.isBlank()) throw new IllegalArgumentException("ID_NODE_REQUIRED");
        int node = number(nodeText.isBlank() ? "0" : nodeText, 0, 1023, "ID_NODE_INVALID");
        if (managed) required(env, "ID_NODE_ALLOCATION");
        String directory =
                managed
                        ? required(env, "ID_NODE_LOCK_DIR")
                        : env.getProperty("ID_NODE_LOCK_DIR", ".bootstrap/id-leases");
        if (directory.isBlank()) throw new IllegalArgumentException("ID_NODE_LOCK_DIR_REQUIRED");
        byte[] key;
        String encoded = env.getProperty("CURSOR_HMAC_KEY", "");
        if (encoded.isBlank()) {
            if (managed) throw new IllegalArgumentException("CURSOR_HMAC_KEY_REQUIRED");
            key = new byte[32];
            new SecureRandom().nextBytes(key);
        } else {
            try {
                key = Base64.getDecoder().decode(encoded);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("CURSOR_HMAC_KEY_INVALID");
            }
            if (key.length < 32 || key.length > 64)
                throw new IllegalArgumentException("CURSOR_HMAC_KEY_INVALID");
        }
        String enabledText = env.getProperty("CSKB_DB_ENABLED", managed ? "true" : "false");
        if (!Set.of("true", "false").contains(enabledText)
                || (managed && !enabledText.equals("true")))
            throw new IllegalArgumentException("DATABASE_CONFIGURATION_INVALID");
        boolean enabled = enabledText.equals("true");
        String url = enabled ? required(env, "CSKB_DB_URL") : "";
        String user = enabled ? required(env, "CSKB_DB_USER") : "";
        String password = enabled ? required(env, "CSKB_DB_PASSWORD") : "";
        if (enabled && !url.startsWith("jdbc:mysql://"))
            throw new IllegalArgumentException("DATABASE_URL_INVALID");
        int publicLimit =
                number(
                        env.getProperty("PUBLIC_JSON_MAX_BYTES", "262144"),
                        1024,
                        1048576,
                        "PUBLIC_BODY_LIMIT_INVALID");
        int internalLimit =
                number(
                        env.getProperty("INTERNAL_JSON_MAX_BYTES", "2097152"),
                        publicLimit,
                        4194304,
                        "INTERNAL_BODY_LIMIT_INVALID");
        return new RuntimeSettings(
                node,
                Path.of(directory),
                key,
                publicLimit,
                internalLimit,
                enabled,
                url,
                user,
                password);
    }

    private static String required(Environment env, String key) {
        String value = env.getProperty(key, "");
        if (value.isBlank()) throw new IllegalArgumentException(key + "_REQUIRED");
        return value;
    }

    private static int number(String value, int min, int max, String category) {
        try {
            int n = Integer.parseInt(value);
            if (n < min || n > max) throw new NumberFormatException();
            return n;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(category);
        }
    }

    public int node() {
        return node;
    }

    public Path nodeDirectory() {
        return nodeDirectory;
    }

    public byte[] cursorKey() {
        return cursorKey.clone();
    }

    public int publicBodyLimit() {
        return publicBodyLimit;
    }

    public int internalBodyLimit() {
        return internalBodyLimit;
    }

    public boolean databaseEnabled() {
        return databaseEnabled;
    }

    String databaseUrl() {
        return databaseUrl;
    }

    String databaseUser() {
        return databaseUser;
    }

    String databasePassword() {
        return databasePassword;
    }

    @Override
    public String toString() {
        return "RuntimeSettings[secrets=REDACTED]";
    }
}
