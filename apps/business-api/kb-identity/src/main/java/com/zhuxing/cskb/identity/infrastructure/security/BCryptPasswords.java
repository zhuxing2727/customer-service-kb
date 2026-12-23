package com.zhuxing.cskb.identity.infrastructure.security;

import com.zhuxing.cskb.identity.application.gateway.Passwords;
import java.nio.charset.StandardCharsets;
import org.springframework.security.crypto.bcrypt.BCrypt;

public final class BCryptPasswords implements Passwords {
    public String hash(String value) {
        return BCrypt.hashpw(value, BCrypt.gensalt(12));
    }

    public boolean matches(String value, String hash) {
        if (value == null || value.getBytes(StandardCharsets.UTF_8).length > 72) return false;
        try {
            return BCrypt.checkpw(value, hash);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
