package com.zhuxing.cskb.ingestion.infrastructure.messaging;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.ingestion.application.gateway.DeletionLedger;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/** Independently deployed immutable deletion ledger; no receipts are synthesized locally. */
public final class HttpDeletionLedger implements DeletionLedger {
    private final URI endpoint;
    private final String token;
    private final ObjectMapper mapper;
    private final HttpClient client;

    public HttpDeletionLedger(URI endpoint, String token, ObjectMapper mapper) {
        if (endpoint.getHost() == null
                || endpoint.getUserInfo() != null
                || endpoint.getQuery() != null
                || endpoint.getFragment() != null
                || !List.of("http", "https").contains(endpoint.getScheme())
                || token == null
                || token.length() < 32)
            throw new IllegalArgumentException("INVALID_DELETION_LEDGER_CONFIGURATION");
        this.endpoint = URI.create(endpoint.toString().replaceAll("/+$", "") + "/");
        this.token = token;
        this.mapper = mapper;
        this.client =
                HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(2))
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build();
    }

    public Receipt appendAndVerify(String tenant, String id, String snapshot) {
        new ResourceId(tenant);
        new ResourceId(id);
        String path = "v1/tenants/" + tenant + "/intents/" + id;
        byte[] body = snapshot.getBytes(StandardCharsets.UTF_8);
        String hash = sha(body);
        var request =
                HttpRequest.newBuilder(endpoint.resolve(path))
                        .timeout(Duration.ofSeconds(15))
                        .header("Authorization", "Bearer " + token)
                        .header("Content-Type", "application/json")
                        .header("If-None-Match", "*")
                        .header("X-Content-SHA256", hash)
                        .PUT(HttpRequest.BodyPublishers.ofByteArray(body))
                        .build();
        response(request, 262144, true);
        // Read-back must prove durable immutable storage and the exact bytes/hash, even on 412
        // replay.
        var proof = read(path, 1048576);
        if (!proof.path("immutable").asBoolean()
                || !proof.path("committed").asBoolean()
                || !hash.equals(proof.path("sha256").asText())
                || !tenant.equals(proof.path("tenantId").asText())
                || !id.equals(proof.path("requestId").asText())
                || !snapshot.equals(proof.path("snapshotJson").asText())
                || proof.path("highWatermark").asLong() < 1) fail();
        return new Receipt(
                proof.path("ledgerKey").asText(),
                Instant.parse(proof.path("confirmedAt").asText()),
                proof.path("highWatermark").asLong(),
                hash);
    }

    public Replay latestVerified(String tenant, Instant cutoff) {
        new ResourceId(tenant);
        String query = java.net.URLEncoder.encode(cutoff.toString(), StandardCharsets.UTF_8);
        var manifest = read("v1/tenants/" + tenant + "/recovery?cutoff=" + query, 1048576);
        if (!manifest.path("immutable").asBoolean()
                || !manifest.path("committed").asBoolean()
                || !tenant.equals(manifest.path("tenantId").asText())
                || !manifest.path("pendingIntentsIncluded").asBoolean()
                || !manifest.path("highWatermark").isIntegralNumber()
                || manifest.path("highWatermark").asLong() < 0) fail();
        Instant covered = Instant.parse(manifest.path("coveredThrough").asText());
        if (covered.isBefore(cutoff)) fail();
        var list = manifest.path("intents");
        if (!list.isArray() || list.size() > 10000) fail();
        if ((manifest.path("highWatermark").asLong() == 0) != list.isEmpty()) fail();
        var snapshots = new ArrayList<String>();
        for (var item : list) {
            String id = new ResourceId(item.path("requestId").asText()).value();
            var proof = read("v1/tenants/" + tenant + "/intents/" + id, 1048576);
            String snapshot = proof.path("snapshotJson").asText();
            if (!proof.path("immutable").asBoolean()
                    || !proof.path("committed").asBoolean()
                    || !tenant.equals(proof.path("tenantId").asText())
                    || !id.equals(proof.path("requestId").asText())
                    || !sha(snapshot.getBytes(StandardCharsets.UTF_8))
                            .equals(item.path("sha256").asText())
                    || !item.path("sha256").asText().equals(proof.path("sha256").asText())) fail();
            snapshots.add(snapshot);
        }
        return new Replay(manifest.path("highWatermark").asLong(), covered, true, snapshots);
    }

    private JsonNode read(String path, int max) {
        var r =
                HttpRequest.newBuilder(endpoint.resolve(path))
                        .timeout(Duration.ofSeconds(15))
                        .header("Authorization", "Bearer " + token)
                        .GET()
                        .build();
        try {
            return mapper.readTree(response(r, max, false));
        } catch (java.io.IOException e) {
            throw new BusinessException(ErrorCode.DEPENDENCY_UNAVAILABLE);
        }
    }

    private byte[] response(HttpRequest r, int max, boolean conditional) {
        try {
            var response = client.send(r, HttpResponse.BodyHandlers.ofInputStream());
            try (var stream = response.body()) {
                if (conditional && response.statusCode() == 412) return new byte[0];
                if (response.statusCode() < 200 || response.statusCode() >= 300) fail();
                byte[] body = stream.readNBytes(max + 1);
                if (body.length > max) fail();
                return body;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException(ErrorCode.DEPENDENCY_UNAVAILABLE);
        } catch (java.io.IOException e) {
            throw new BusinessException(ErrorCode.DEPENDENCY_UNAVAILABLE);
        }
    }

    private static String sha(byte[] b) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void fail() {
        throw new BusinessException(ErrorCode.DEPENDENCY_UNAVAILABLE);
    }
}
