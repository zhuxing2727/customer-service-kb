package com.zhuxing.cskb.boot.security;

import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

@Configuration
public class AuthActivationGuard {
    public AuthActivationGuard(Environment env) {
        if (java.util.Set.of("production", "staging").contains(env.getProperty("APP_ENV", "local"))
                && !env.getProperty("CSKB_AUTH_ENABLED", "false").equals("true"))
            throw new IllegalArgumentException("AUTH_REQUIRED_IN_MANAGED_ENVIRONMENT");
    }
}
