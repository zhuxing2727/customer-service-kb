package com.zhuxing.cskb.ingestion.infrastructure.storage;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.ingestion.application.gateway.IngestionRebuildStore;
import com.zhuxing.cskb.platform.api.ObjectStorage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Pins actual S3 versions and hashes before sealing one deterministic NDJSON rebuild object. */
public final class VerifiedRebuildArtifactStore implements IngestionRebuildStore {
    private static final int LIMIT = 32 * 1024 * 1024;
    private final ObjectStorage reader;
    private final ObjectStorage writer;
    private final String bucket;
    private final ObjectMapper json;

    public VerifiedRebuildArtifactStore(
            ObjectStorage reader, ObjectStorage writer, String bucket, ObjectMapper json) {
        this.reader = reader;
        this.writer = writer;
        this.bucket = bucket;
        this.json = json;
    }

    public String materialize(String inputJson, String resultJson) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException(
                    "ARTIFACT_MATERIALIZATION_OUTSIDE_TRANSACTION_REQUIRED");
        var input = parse(inputJson.getBytes(StandardCharsets.UTF_8));
        var result = parse(resultJson.getBytes(StandardCharsets.UTF_8));
        for (String id :
                List.of("tenantId", "kbId", "documentId", "versionId", "jobId", "manifestId")) {
            if (!input.path(id).asText().matches("[1-9][0-9]{0,19}")
                    || !input.path(id).equals(result.path(id))) invalid();
        }
        if (!bucket.equals(input.path("source").path("bucket").asText())) invalid();
        String prefix =
                "artifacts/"
                        + input.path("tenantId").asText()
                        + "/"
                        + input.path("versionId").asText()
                        + "/"
                        + input.path("manifestId").asText()
                        + "/";
        var manifestRef = result.path("manifestObject");
        String manifestKey = manifestRef.path("objectKey").asText();
        scoped(manifestKey, prefix);
        var pinnedManifest =
                pin(
                        manifestKey,
                        manifestRef.path("versionId").asText(null),
                        result.path("manifestSha256").asText(),
                        1024 * 1024);
        var manifestBytes = read(pinnedManifest, 1024 * 1024);
        if (manifestBytes.length != manifestRef.path("byteLength").asLong(-1)) invalid();
        var manifest = parse(manifestBytes);
        for (String field :
                List.of(
                        "tenantId",
                        "kbId",
                        "documentId",
                        "versionId",
                        "jobId",
                        "manifestId",
                        "sourceSha256",
                        "parserSignature",
                        "chunkSignature")) {
            if (!input.path(field).equals(manifest.path(field))) invalid();
        }
        if (manifest.path("schemaVersion").asInt() != 1
                || manifest.path("attempt").asInt() != input.path("attempt").asInt()
                || manifest.path("fencingToken").asLong() != input.path("fencingToken").asLong()
                || !input.path("chunkIds").isArray()) invalid();
        int expected = manifest.path("chunkCount").asInt(-1);
        var chunks = input.path("chunkIds");
        if (expected < 1
                || expected > 2000
                || chunks.size() != expected
                || result.path("chunkCount").asInt(-1) != expected
                || !manifest.path("chunkFiles").isArray()
                || manifest.path("chunkFiles").isEmpty()
                || manifest.path("chunkFiles").size() > 2000) invalid();
        var aggregate = new ByteArrayOutputStream();
        var seenFiles = new HashSet<String>();
        var seenChunks = new HashSet<String>();
        int ordinal = 0;
        for (var file : manifest.path("chunkFiles")) {
            String key = file.path("objectKey").asText();
            scoped(key, prefix + "chunks/");
            if (!seenFiles.add(key)) invalid();
            int declared = file.path("chunkCount").asInt(-1);
            if (declared < 1 || declared > 500) invalid();
            var object = pin(key, null, file.path("sha256").asText(), LIMIT);
            String text = new String(read(object, LIMIT), StandardCharsets.UTF_8);
            int count = 0;
            for (String line : text.split("\n")) {
                if (line.isBlank()) continue;
                if (line.getBytes(StandardCharsets.UTF_8).length > 128 * 1024
                        || ordinal >= expected) invalid();
                var chunk = parse(line.getBytes(StandardCharsets.UTF_8));
                for (String field :
                        List.of("tenantId", "kbId", "documentId", "versionId", "manifestId"))
                    if (!input.path(field).equals(chunk.path(field))) invalid();
                String content = chunk.path("content").asText();
                byte[] contentBytes = content.getBytes(StandardCharsets.UTF_8);
                String id = chunk.path("chunkId").asText();
                if (chunk.path("schemaVersion").asInt() != 1
                        || chunk.path("chunkOrdinal").asInt(-1) != ordinal
                        || !id.equals(chunks.get(ordinal).asText())
                        || !seenChunks.add(id)
                        || contentBytes.length < 1
                        || contentBytes.length > 16384
                        || !sha(contentBytes).equals(chunk.path("contentSha256").asText()))
                    invalid();
                byte[] canonical = chunk.toString().getBytes(StandardCharsets.UTF_8);
                if ((long) aggregate.size() + canonical.length + 1 > LIMIT)
                    throw new BusinessException(ErrorCode.FILE_TOO_LARGE);
                aggregate.writeBytes(canonical);
                aggregate.write('\n');
                ordinal++;
                count++;
            }
            if (count != declared) invalid();
        }
        if (ordinal != expected) invalid();
        byte[] bytes = aggregate.toByteArray();
        String digest = sha(bytes);
        String key = prefix + "chunks/rebuild-" + digest + ".ndjson";
        ObjectStorage.StoredObject sealed;
        try {
            sealed = writer.putImmutable(key, bytes, "application/x-ndjson");
        } catch (BusinessException conflict) {
            if (conflict.code() != ErrorCode.VERSION_CONFLICT) throw conflict;
            sealed = pin(key, null, digest, LIMIT);
        }
        if (!key.equals(sealed.objectKey())
                || !digest.equals(sealed.sha256())
                || sealed.byteLength() != bytes.length) invalid();
        // A successful PUT or conflict is followed by a version-pinned byte read, not a receipt.
        sealed = pin(key, sealed.versionId(), digest, LIMIT);
        if (!java.util.Arrays.equals(bytes, read(sealed, LIMIT))) invalid();
        var references = json.createObjectNode().put("schemaVersion", 1);
        references.set("chunkArtifact", reference(sealed));
        references.set("source", reference(sealed).put("bucket", bucket));
        references.set("existingManifestObject", reference(pinnedManifest));
        references.set("existingManifestSource", reference(pinnedManifest));
        return references.toString();
    }

    private ObjectStorage.StoredObject pin(
            String key, String version, String expectedSha, int maxBytes) {
        if (expectedSha == null || !expectedSha.matches("[a-f0-9]{64}")) invalid();
        var object = reader.inspect(key, version, maxBytes);
        if (!key.equals(object.objectKey())
                || !expectedSha.equals(object.sha256())
                || object.byteLength() < 1
                || object.byteLength() > maxBytes
                || (version != null && !version.equals(normalizeVersion(object.versionId()))))
            invalid();
        return new ObjectStorage.StoredObject(
                key,
                normalizeVersion(object.versionId()),
                object.byteLength(),
                object.sha256(),
                object.contentType());
    }

    private byte[] read(ObjectStorage.StoredObject object, int maxBytes) {
        byte[] bytes = reader.read(object.objectKey(), object.versionId(), maxBytes);
        if (bytes.length != object.byteLength() || !sha(bytes).equals(object.sha256())) invalid();
        return bytes;
    }

    private ObjectNode reference(ObjectStorage.StoredObject object) {
        return json.createObjectNode()
                .put("objectKey", object.objectKey())
                .put("versionId", normalizeVersion(object.versionId()))
                .put("sha256", object.sha256())
                .put("byteLength", object.byteLength());
    }

    private JsonNode parse(byte[] bytes) {
        try {
            var value =
                    json.reader()
                            .with(
                                    com.fasterxml.jackson.databind.DeserializationFeature
                                            .FAIL_ON_TRAILING_TOKENS)
                            .readTree(bytes);
            if (value == null || !value.isObject()) invalid();
            return value;
        } catch (java.io.IOException error) {
            throw new BusinessException(ErrorCode.EVIDENCE_INVALID);
        }
    }

    private static String normalizeVersion(String value) {
        if (value != null && value.isBlank()) invalid();
        return value == null ? "null" : value;
    }

    private static void scoped(String key, String prefix) {
        if (!key.startsWith(prefix)
                || key.contains("..")
                || key.contains("\\")
                || key.length() > 512) invalid();
    }

    private static String sha(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static void invalid() {
        throw new BusinessException(ErrorCode.EVIDENCE_INVALID);
    }
}
