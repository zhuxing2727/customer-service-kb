package com.zhuxing.cskb.boot.security;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

public final class LoginThrottle {
    private final StringRedisTemplate redis;
    private final AuthSettings settings;
    private static final DefaultRedisScript<Long> COUNT =
            new DefaultRedisScript<>(
                    "local n=redis.call('INCR',KEYS[1]); if n==1 or"
                            + " redis.call('PTTL',KEYS[1])<0 then"
                            + " redis.call('PEXPIRE',KEYS[1],60000) end; return n",
                    Long.class);

    public LoginThrottle(StringRedisTemplate redis, AuthSettings settings) {
        this.redis = redis;
        this.settings = settings;
    }

    public String key(String kind, String input) {
        try {
            return settings.namespace
                    + ":limit:"
                    + kind
                    + ":"
                    + HexFormat.of()
                            .formatHex(
                                    MessageDigest.getInstance("SHA-256")
                                            .digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("HASH_UNAVAILABLE");
        }
    }

    public void check(String normalizedLogin, String remoteAddress) {
        Long account = redis.execute(COUNT, List.of(key("account", normalizedLogin)));
        Long address = redis.execute(COUNT, List.of(key("address", remoteAddress)));
        if (account == null || address == null)
            throw new BusinessException(ErrorCode.DEPENDENCY_UNAVAILABLE);
        if (account > 5 || address > 50) throw new BusinessException(ErrorCode.RATE_LIMITED);
    }
}
