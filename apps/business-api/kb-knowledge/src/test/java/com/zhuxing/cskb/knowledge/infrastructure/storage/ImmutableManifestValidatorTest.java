package com.zhuxing.cskb.knowledge.infrastructure.storage;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.knowledge.api.ManifestImport;
import com.zhuxing.cskb.knowledge.application.gateway.ManifestJobGateway;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ImmutableManifestValidatorTest {
    private final ObjectMapper json = new ObjectMapper();
    private final Map<String, byte[]> objects = new HashMap<>();
    private final String prefix = "artifacts/1/5/7/";
    private ObjectNode manifest, chunk;
    private ManifestJobGateway.Allocation allocation;

    private ResourceId id(String value) {
        return new ResourceId(value);
    }

    private byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private String sha(byte[] value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value));
    }

    @BeforeEach
    void setup() throws Exception {
        String text = "退货😀";
        chunk = json.createObjectNode();
        chunk.put("schemaVersion", 1);
        chunk.put("tenantId", "1");
        chunk.put("kbId", "3");
        chunk.put("documentId", "4");
        chunk.put("versionId", "5");
        chunk.put("manifestId", "7");
        chunk.put("chunkId", "8");
        chunk.put("chunkOrdinal", 0);
        chunk.put("content", text);
        chunk.put("contentSha256", sha(bytes(text)));
        chunk.put("tokenCount", bytes(text).length);
        chunk.put("charStart", 0);
        chunk.put("charEnd", 3);
        chunk.putNull("pageStart");
        chunk.putNull("pageEnd");
        chunk.putNull("headingPath");
        chunk.put("blockType", "PARAGRAPH");
        chunk.put("sourceQuality", "NORMAL");
        var anchor = chunk.putObject("anchor");
        anchor.put("schemaVersion", 1);
        anchor.put("kind", "TEXT_RANGE");
        anchor.put("startChar", 0);
        anchor.put("endChar", 3);
        anchor.putNull("pageStart");
        anchor.putNull("pageEnd");
        anchor.putArray("headingPath");
        anchor.put("blockType", "PARAGRAPH");
        anchor.putNull("tableRowStart");
        anchor.putNull("tableRowEnd");
        var normalized = json.createObjectNode();
        normalized.put("schemaVersion", 1);
        normalized.put("text", text);
        normalized.putArray("blocks");
        objects.put(prefix + "normalized", json.writeValueAsBytes(normalized));
        manifest = json.createObjectNode();
        manifest.put("schemaVersion", 1);
        manifest.put("tenantId", "1");
        manifest.put("kbId", "3");
        manifest.put("documentId", "4");
        manifest.put("versionId", "5");
        manifest.put("jobId", "6");
        manifest.put("manifestId", "7");
        manifest.put("attempt", 1);
        manifest.put("fencingToken", 9);
        manifest.put("sourceSha256", "a".repeat(64));
        manifest.put("parserSignature", "parser-v1");
        manifest.put("chunkSignature", "chunk-v1");
        manifest.put("chunkCount", 1);
        var signature = new TreeMap<String, Object>();
        signature.put("source", "a".repeat(64));
        signature.put("parser", "parser-v1");
        signature.put("chunk", "chunk-v1");
        signature.put("contents", List.of(chunk.get("contentSha256").asText()));
        manifest.put("contentSignature", sha(json.writeValueAsBytes(signature)));
        manifest.put("normalizedTextSha256", sha(bytes(text)));
        manifest.put("createdAt", "2026-12-07T00:00:00Z");
        var stats = manifest.putObject("processingStats");
        stats.put("sourceBytes", 10);
        stats.put("normalizedCharacters", 3);
        stats.putNull("pageCount");
        stats.putArray("warnings");
        var part = manifest.putArray("chunkFiles").addObject();
        part.put("objectKey", prefix + "chunks/0000.ndjson");
        part.put("sha256", "b".repeat(64));
        part.put("chunkCount", 1);
        var build = manifest.putArray("indexBuilds").addObject();
        build.put("generation", "g1");
        build.put("indexBuildId", "10");
        build.put("embeddingSignature", "c".repeat(64));
        build.put("dimension", 3);
        allocation =
                new ManifestJobGateway.Allocation(
                        "a".repeat(64),
                        "parser-v1",
                        "chunk-v1",
                        List.of(id("8")),
                        List.of(
                                new ManifestJobGateway.BuildAllocation(
                                        id("10"),
                                        "g1",
                                        "c".repeat(64),
                                        3,
                                        "kb_chunks_g1_v1",
                                        1,
                                        "d".repeat(64))));
    }

    private ManifestImport.Command command() throws Exception {
        byte[] part = bytes(json.writeValueAsString(chunk) + "\n");
        objects.put(prefix + "chunks/0000.ndjson", part);
        ((ObjectNode) manifest.get("chunkFiles").get(0)).put("sha256", sha(part));
        byte[] root = json.writeValueAsBytes(manifest);
        objects.put(prefix + "manifest", root);
        return new ManifestImport.Command(
                id("1"),
                id("3"),
                id("4"),
                id("5"),
                id("6"),
                id("7"),
                1,
                9,
                prefix + "manifest",
                sha(root));
    }

    private ImmutableManifestValidator validator() {
        return new ImmutableManifestValidator(
                (tenant, key) -> new ByteArrayInputStream(objects.get(key)), json);
    }

    private void invalid() throws Exception {
        var command = command();
        assertEquals(
                ErrorCode.EVIDENCE_INVALID,
                assertThrows(
                                BusinessException.class,
                                () -> validator().validate(command, allocation))
                        .code());
    }

    @Test
    void acceptsWorkerCompatibleHashesAndCodePointOffsets() throws Exception {
        var value = validator().validate(command(), allocation);
        assertEquals("退货😀", value.chunks().getFirst().content());
        assertEquals(3, value.chunks().getFirst().charEnd());
        assertEquals(1, value.builds().size());
        assertTrue(value.manifest().indexTargetsJson().contains("chunkObjectKeys"));
    }

    @Test
    void rejectsUnallocatedChunkEvenWithValidObjectHash() throws Exception {
        chunk.put("chunkId", "99");
        invalid();
    }

    @Test
    void rejectsNonContiguousOrdinal() throws Exception {
        chunk.put("chunkOrdinal", 1);
        invalid();
    }

    @Test
    void rejectsCrossVersionObjectPath() throws Exception {
        ((ObjectNode) manifest.get("chunkFiles").get(0))
                .put("objectKey", "artifacts/1/999/7/chunks/0000.ndjson");
        invalid();
    }

    @Test
    void rejectsTraversalSegments() throws Exception {
        ((ObjectNode) manifest.get("chunkFiles").get(0))
                .put("objectKey", prefix + "chunks/../0000.ndjson");
        invalid();
    }

    @Test
    void rejectsModelDimensionDifferentFromAllocation() throws Exception {
        ((ObjectNode) manifest.get("indexBuilds").get(0)).put("dimension", 4);
        invalid();
    }

    @Test
    void rejectsUnknownAnchorField() throws Exception {
        ((ObjectNode) chunk.get("anchor")).put("url", "untrusted");
        invalid();
    }

    @Test
    void rejectsCurrentSourceMismatch() throws Exception {
        manifest.put("sourceSha256", "b".repeat(64));
        invalid();
    }

    @Test
    void rejectsContentChangedAfterHashing() throws Exception {
        chunk.put("content", "篡改😀");
        invalid();
    }

    @Test
    void rejectsNormalizedObjectChangedAfterManifest() throws Exception {
        var normalized = json.createObjectNode();
        normalized.put("schemaVersion", 1);
        normalized.put("text", "修改😀");
        normalized.putArray("blocks");
        objects.put(prefix + "normalized", json.writeValueAsBytes(normalized));
        invalid();
    }

    @Test
    void rejectsDuplicateJsonFieldEvenWhenManifestHashMatches() throws Exception {
        var c = command();
        byte[] altered =
                bytes(
                        new String(objects.get(prefix + "manifest"), StandardCharsets.UTF_8)
                                .replace(
                                        "\"schemaVersion\":1",
                                        "\"schemaVersion\":1,\"schemaVersion\":1"));
        objects.put(prefix + "manifest", altered);
        var forged =
                new ManifestImport.Command(
                        c.tenantId(),
                        c.kbId(),
                        c.documentId(),
                        c.versionId(),
                        c.jobId(),
                        c.manifestId(),
                        c.attempt(),
                        c.fencingToken(),
                        c.manifestObjectKey(),
                        sha(altered));
        assertEquals(
                ErrorCode.EVIDENCE_INVALID,
                assertThrows(
                                BusinessException.class,
                                () -> validator().validate(forged, allocation))
                        .code());
    }
}
