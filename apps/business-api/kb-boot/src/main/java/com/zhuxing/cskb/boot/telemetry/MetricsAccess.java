package com.zhuxing.cskb.boot.telemetry;

import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.Set;

/** Uses the actual socket peer and rejects proxy claims; tokens never become log fields. */
public final class MetricsAccess {
    private static final Set<String> IPV6_LOOPBACK =
            Set.of("::1", "0:0:0:0:0:0:0:1", "0000:0000:0000:0000:0000:0000:0000:0001");
    private final byte[] token;

    public MetricsAccess(String token) {
        this.token = token == null ? new byte[0] : token.getBytes(StandardCharsets.UTF_8);
        if (this.token.length != 0
                && (this.token.length < 32
                        || this.token.length > 256
                        || !token.matches("[A-Za-z0-9._~-]+"))) {
            throw new IllegalArgumentException("METRICS_TOKEN_REQUIRES_32_TO_256_ASCII_CHARACTERS");
        }
    }

    public boolean allows(HttpServletRequest request) {
        if (token.length == 0
                || !"GET".equals(request.getMethod())
                || !loopback(request.getRemoteAddr())) {
            return false;
        }
        for (String name : Collections.list(request.getHeaderNames())) {
            String lower = name.toLowerCase(java.util.Locale.ROOT);
            if (lower.equals("forwarded")
                    || lower.startsWith("x-forwarded-")
                    || lower.equals("x-real-ip")) {
                return false;
            }
        }
        var headers = Collections.list(request.getHeaders("Authorization"));
        if (headers.size() != 1) {
            return false;
        }
        String value = headers.get(0);
        if (!value.startsWith("Bearer ") || value.length() > 263) {
            return false;
        }
        return MessageDigest.isEqual(token, value.substring(7).getBytes(StandardCharsets.UTF_8));
    }

    private boolean loopback(String address) {
        if (address != null && IPV6_LOOPBACK.contains(address)) {
            return true;
        }
        if (address == null || !address.matches("127\\.[0-9]{1,3}\\.[0-9]{1,3}\\.[0-9]{1,3}")) {
            return false;
        }
        for (String part : address.split("\\.")) {
            if (Integer.parseInt(part) > 255) {
                return false;
            }
        }
        return true;
    }
}
