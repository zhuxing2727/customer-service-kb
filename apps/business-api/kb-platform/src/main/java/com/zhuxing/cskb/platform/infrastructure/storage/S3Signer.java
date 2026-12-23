package com.zhuxing.cskb.platform.infrastructure.storage;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** AWS Signature V4, path-style S3. Endpoint and credentials come only from deployment config. */
public final class S3Signer {
    private final URI endpoint;
    private final String bucket, region, accessKey, secretKey;
    private final Clock clock;
    private static final DateTimeFormatter TIMESTAMP =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);

    public S3Signer(
            URI endpoint,
            String bucket,
            String region,
            String accessKey,
            String secretKey,
            Clock clock) {
        if (endpoint.getHost() == null
                || endpoint.getUserInfo() != null
                || endpoint.getRawQuery() != null
                || endpoint.getFragment() != null
                || !java.util.Set.of("http", "https").contains(endpoint.getScheme())
                || !java.util.Set.of("", "/").contains(endpoint.getPath())
                || bucket == null
                || !bucket.matches("[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]")
                || region == null
                || !region.matches("[a-z0-9-]{1,64}")
                || accessKey == null
                || accessKey.isBlank()
                || secretKey == null
                || secretKey.isBlank())
            throw new IllegalArgumentException("INVALID_OBJECT_STORAGE_CONFIGURATION");
        this.endpoint = endpoint;
        this.bucket = bucket;
        this.region = region;
        this.accessKey = accessKey;
        this.secretKey = secretKey;
        this.clock = clock;
    }

    public URI presign(
            String method,
            String key,
            Map<String, String> query,
            Map<String, String> extraHeaders,
            Duration ttl) {
        if (ttl.isNegative() || ttl.isZero() || ttl.compareTo(Duration.ofMinutes(5)) > 0)
            throw new IllegalArgumentException("INVALID_SIGNED_URL_TTL");
        String date = TIMESTAMP.format(clock.instant()), scope = scope(date);
        var headers = headers(extraHeaders);
        var params = new TreeMap<>(query);
        params.put("X-Amz-Algorithm", "AWS4-HMAC-SHA256");
        params.put("X-Amz-Credential", accessKey + "/" + scope);
        params.put("X-Amz-Date", date);
        params.put("X-Amz-Expires", Long.toString(ttl.toSeconds()));
        params.put("X-Amz-SignedHeaders", String.join(";", headers.keySet()));
        String encoded = query(params);
        String canonical = canonical(method, key, encoded, headers, "UNSIGNED-PAYLOAD");
        String signature = signature(date, scope, canonical);
        return URI.create(base() + path(key) + "?" + encoded + "&X-Amz-Signature=" + signature);
    }

    public Map<String, String> sign(
            String method,
            String key,
            Map<String, String> query,
            Map<String, String> extraHeaders,
            String payloadHash) {
        String date = TIMESTAMP.format(clock.instant()), scope = scope(date);
        var headers = headers(extraHeaders);
        headers.put("x-amz-date", date);
        headers.put("x-amz-content-sha256", payloadHash);
        String signedNames = String.join(";", headers.keySet());
        String signature =
                signature(date, scope, canonical(method, key, query(query), headers, payloadHash));
        headers.put(
                "authorization",
                "AWS4-HMAC-SHA256 Credential="
                        + accessKey
                        + "/"
                        + scope
                        + ", SignedHeaders="
                        + signedNames
                        + ", Signature="
                        + signature);
        headers.remove("host");
        return headers;
    }

    public URI uri(String key, Map<String, String> params) {
        String query = query(params);
        return URI.create(base() + path(key) + (query.isEmpty() ? "" : "?" + query));
    }

    private TreeMap<String, String> headers(Map<String, String> extra) {
        var result = new TreeMap<String, String>();
        extra.forEach(
                (k, v) -> {
                    if (v == null || v.contains("\r") || v.contains("\n"))
                        throw new IllegalArgumentException("INVALID_SIGNED_HEADER");
                    result.put(
                            k.toLowerCase(java.util.Locale.ROOT), v.trim().replaceAll(" +", " "));
                });
        result.put("host", endpoint.getRawAuthority());
        return result;
    }

    private String base() {
        return endpoint.getScheme() + "://" + endpoint.getRawAuthority();
    }

    private String path(String key) {
        if (key.isEmpty()) return "/" + bucket;
        validateKey(key);
        return "/"
                + bucket
                + "/"
                + java.util.Arrays.stream(key.split("/", -1))
                        .map(S3Signer::encode)
                        .collect(java.util.stream.Collectors.joining("/"));
    }

    public static void validateKey(String key) {
        if (key == null
                || key.length() > 512
                || !key.matches("(quarantine|originals|artifacts)/[A-Za-z0-9._/-]+")
                || key.contains("..")
                || key.contains("//")
                || key.endsWith("/")) throw new IllegalArgumentException("INVALID_OBJECT_KEY");
    }

    public static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8)
                .replace("+", "%20")
                .replace("%7E", "~")
                .replace("*", "%2A");
    }

    public static String sha256(byte[] value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value));
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String query(Map<String, String> params) {
        return params.entrySet().stream()
                .map(e -> Map.entry(encode(e.getKey()), encode(e.getValue())))
                .sorted(Map.Entry.comparingByKey())
                .map(e -> e.getKey() + "=" + e.getValue())
                .collect(java.util.stream.Collectors.joining("&"));
    }

    private String scope(String date) {
        return date.substring(0, 8) + "/" + region + "/s3/aws4_request";
    }

    private String canonical(
            String method,
            String key,
            String query,
            TreeMap<String, String> headers,
            String payloadHash) {
        String block =
                headers.entrySet().stream()
                        .map(e -> e.getKey() + ":" + e.getValue() + "\n")
                        .collect(java.util.stream.Collectors.joining());
        return method
                + "\n"
                + path(key)
                + "\n"
                + query
                + "\n"
                + block
                + "\n"
                + String.join(";", headers.keySet())
                + "\n"
                + payloadHash;
    }

    private String signature(String date, String scope, String canonical) {
        byte[] key =
                hmac(("AWS4" + secretKey).getBytes(StandardCharsets.UTF_8), date.substring(0, 8));
        key = hmac(key, region);
        key = hmac(key, "s3");
        key = hmac(key, "aws4_request");
        return HexFormat.of()
                .formatHex(
                        hmac(
                                key,
                                "AWS4-HMAC-SHA256\n"
                                        + date
                                        + "\n"
                                        + scope
                                        + "\n"
                                        + sha256(canonical.getBytes(StandardCharsets.UTF_8))));
    }

    private static byte[] hmac(byte[] key, String value) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
        } catch (java.security.GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
