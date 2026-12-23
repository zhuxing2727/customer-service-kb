package com.zhuxing.cskb.platform.api;

import java.time.Duration;
import java.util.Map;

public interface ServiceTokens {
    String issue(String audience, String subject, Map<String, Object> scopeClaims, Duration ttl);

    Map<String, Object> verify(String token, String audience);
}
