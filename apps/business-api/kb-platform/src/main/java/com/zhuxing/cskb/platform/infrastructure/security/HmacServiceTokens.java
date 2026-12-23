package com.zhuxing.cskb.platform.infrastructure.security;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.platform.api.ServiceTokens;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public final class HmacServiceTokens implements ServiceTokens {
    private final byte[] secret;
    private final Clock clock;
    private final ObjectMapper json;
    private static final Base64.Encoder ENCODE = Base64.getUrlEncoder().withoutPadding();
    private static final Set<String> RESERVED =
            Set.of("iss", "aud", "sub", "iat", "nbf", "exp", "jti");

    public HmacServiceTokens(String secret, Clock clock, ObjectMapper json) {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32)
            throw new IllegalArgumentException("SERVICE_JWT_SECRET_TOO_SHORT");
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.clock = clock;
        this.json = json.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
    }

    public String issue(String audience, String subject, Map<String, Object> scope, Duration ttl) {
        if (!Set.of("cskb-java", "cskb-ai").contains(audience)
                || !Set.of("cskb-java", "cskb-worker").contains(subject)
                || ttl.isNegative()
                || ttl.isZero()
                || ttl.toSeconds() > 60
                || scope.keySet().stream().anyMatch(RESERVED::contains))
            throw new IllegalArgumentException("INVALID_SERVICE_TOKEN_SCOPE");
        var claims = new LinkedHashMap<String, Object>(scope);
        long now = clock.instant().getEpochSecond();
        claims.put("iss", "cskb-control");
        claims.put("aud", audience);
        claims.put("sub", subject);
        claims.put("iat", now);
        claims.put("nbf", now);
        claims.put("exp", now + ttl.toSeconds());
        claims.put("jti", UUID.randomUUID().toString());
        try {
            String unsigned =
                    ENCODE.encodeToString(
                                    json.writeValueAsBytes(Map.of("alg", "HS256", "typ", "JWT")))
                            + "."
                            + ENCODE.encodeToString(json.writeValueAsBytes(claims));
            String token = unsigned + "." + ENCODE.encodeToString(hmac(unsigned));
            verify(token, audience);
            return token;
        } catch (java.io.IOException ex) {
            throw new IllegalArgumentException("INVALID_TOKEN_CLAIMS", ex);
        }
    }

    public Map<String, Object> verify(String token, String audience) {
        try {
            if (token == null || token.length() > 16384) throw new IllegalArgumentException();
            String[] parts = token.split("\\.", -1);
            if (parts.length != 3
                    || java.util.Arrays.stream(parts).anyMatch(x -> !x.matches("[A-Za-z0-9_-]+")))
                throw new IllegalArgumentException();
            var decoder = Base64.getUrlDecoder();
            var header = json.readTree(decoder.decode(parts[0]));
            if (!header.path("alg").asText().equals("HS256")
                    || !header.path("typ").asText().equals("JWT")
                    || header.size() != 2
                    || !MessageDigest.isEqual(
                            decoder.decode(parts[2]), hmac(parts[0] + "." + parts[1])))
                throw new IllegalArgumentException();
            var node = json.readTree(decoder.decode(parts[1]));
            long now = clock.instant().getEpochSecond();
            if (!node.path("iss").asText().equals("cskb-control")
                    || !node.path("aud").asText().equals(audience)
                    || !Set.of("cskb-java", "cskb-worker").contains(node.path("sub").asText())
                    || !node.path("iat").isIntegralNumber()
                    || !node.path("exp").isIntegralNumber()
                    || !node.path("nbf").isIntegralNumber()
                    || node.path("iat").asLong() > now + 5
                    || node.path("nbf").asLong() > now + 5
                    || node.path("exp").asLong() <= now
                    || node.path("exp").asLong() - node.path("iat").asLong() > 60
                    || node.path("exp").asLong() <= node.path("iat").asLong()
                    || !node.path("scope").isArray()
                    || node.path("scope").isEmpty()) throw new IllegalArgumentException();
            UUID.fromString(node.path("jti").asText());
            new ResourceId(node.path("tenantId").asText());
            for (var item : node.path("scope"))
                if (!item.isTextual()
                        || !(item.asText().matches("[a-z]+:[a-z]+")
                                || item.asText().equals("rerank")))
                    throw new IllegalArgumentException();
            return java.util.Collections.unmodifiableMap(
                    json.convertValue(node, new TypeReference<Map<String, Object>>() {}));
        } catch (Exception ex) {
            throw new IllegalArgumentException("INVALID_SERVICE_TOKEN");
        }
    }

    private byte[] hmac(String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
        } catch (java.security.GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
