package com.zhuxing.cskb.knowledge.infrastructure.storage;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.knowledge.api.ManifestImport;
import com.zhuxing.cskb.knowledge.application.gateway.ManifestJobGateway;
import com.zhuxing.cskb.knowledge.application.gateway.ManifestObjectReader;
import com.zhuxing.cskb.knowledge.application.gateway.ManifestValidationGateway;
import com.zhuxing.cskb.knowledge.domain.model.DocumentData.*;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;

public final class ImmutableManifestValidator implements ManifestValidationGateway {
    public static final int MANIFEST_LIMIT = 262144;
    public static final int PART_LIMIT = 12 * 1024 * 1024;
    public static final int NORMALIZED_LIMIT = 40 * 1024 * 1024;
    public static final int TOTAL_LIMIT = 80 * 1024 * 1024;
    private final ManifestObjectReader objects;
    private final ObjectMapper json;
    private final ManifestSchemaValidator schemas = new ManifestSchemaValidator();
    private final JsonNode manifestSchema;
    private final JsonNode chunkSchema;

    public ImmutableManifestValidator(ManifestObjectReader objects, ObjectMapper json) {
        this.objects = objects;
        this.json =
                json.copy()
                        .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        try (var manifest =
                        getClass()
                                .getResourceAsStream("/contracts/knowledge/manifest.schema.json");
                var chunk =
                        getClass().getResourceAsStream("/contracts/knowledge/chunk.schema.json")) {
            if (manifest == null || chunk == null)
                throw new IllegalStateException("MANIFEST_SCHEMAS_MISSING");
            manifestSchema = this.json.readTree(manifest);
            chunkSchema = this.json.readTree(chunk);
        } catch (java.io.IOException error) {
            throw new IllegalStateException(error);
        }
    }

    @Override
    public ValidatedManifest validate(
            ManifestImport.Command command, ManifestJobGateway.Allocation allocation) {
        try {
            return checked(command, allocation);
        } catch (BusinessException error) {
            throw error;
        } catch (com.fasterxml.jackson.core.JsonProcessingException
                | java.nio.charset.CharacterCodingException error) {
            throw new BusinessException(ErrorCode.EVIDENCE_INVALID);
        } catch (java.io.IOException error) {
            throw new BusinessException(ErrorCode.DEPENDENCY_UNAVAILABLE);
        } catch (IllegalArgumentException
                | ArithmeticException
                | java.time.DateTimeException error) {
            throw new BusinessException(ErrorCode.EVIDENCE_INVALID);
        }
    }

    private ValidatedManifest checked(
            ManifestImport.Command c, ManifestJobGateway.Allocation allocation)
            throws java.io.IOException {
        require(
                c != null
                        && c.tenantId() != null
                        && c.kbId() != null
                        && c.documentId() != null
                        && c.versionId() != null
                        && c.jobId() != null
                        && c.manifestId() != null
                        && c.attempt() > 0
                        && c.fencingToken() > 0);
        String prefix =
                "artifacts/"
                        + c.tenantId().value()
                        + "/"
                        + c.versionId().value()
                        + "/"
                        + c.manifestId().value()
                        + "/";
        key(c.manifestObjectKey(), prefix);
        byte[] bytes = read(c.tenantId(), c.manifestObjectKey(), MANIFEST_LIMIT);
        require(digest(bytes).equals(c.manifestSha256()));
        JsonNode root = json.readTree(bytes);
        schemas.validate(manifestSchema, root);
        scope(root, c, true);
        require(
                id(root, "jobId").equals(c.jobId())
                        && number(root, "attempt") == c.attempt()
                        && longNumber(root, "fencingToken") == c.fencingToken());
        require(
                root.get("sourceSha256").asText().equals(allocation.sourceSha256())
                        && root.get("parserSignature").asText().equals(allocation.parserSignature())
                        && root.get("chunkSignature").asText().equals(allocation.chunkSignature()));
        int count = number(root, "chunkCount");
        require(
                count == allocation.chunkIds().size()
                        && new HashSet<>(allocation.chunkIds()).size() == count);
        var stats = root.get("processingStats");
        require(longNumber(stats, "sourceBytes") <= 20L * 1024 * 1024);
        long characters = longNumber(stats, "normalizedCharacters");
        Integer pageCount = nullableInt(stats, "pageCount");
        byte[] normalizedBytes = read(c.tenantId(), prefix + "normalized", NORMALIZED_LIMIT);
        JsonNode normalized = json.readTree(normalizedBytes);
        require(
                normalized.isObject()
                        && normalized.path("schemaVersion").isInt()
                        && normalized.path("schemaVersion").intValue() == 1
                        && normalized.path("text").isTextual()
                        && normalized.path("blocks").isArray());
        String text = normalized.get("text").asText();
        require(
                digest(utf8(text)).equals(root.get("normalizedTextSha256").asText())
                        && text.codePointCount(0, text.length()) == characters);
        List<Chunk> chunks = new ArrayList<>();
        Set<String> files = new HashSet<>();
        List<String> objectKeys = new ArrayList<>();
        long total = (long) bytes.length + normalizedBytes.length;
        for (JsonNode part : root.get("chunkFiles")) {
            String objectKey = part.get("objectKey").asText();
            key(objectKey, prefix + "chunks/");
            require(files.add(objectKey));
            objectKeys.add(objectKey);
            byte[] data = read(c.tenantId(), objectKey, PART_LIMIT);
            total += data.length;
            require(total <= TOTAL_LIMIT);
            require(digest(data).equals(part.get("sha256").asText()));
            int first = chunks.size();
            int start = 0;
            for (int end = 0; end <= data.length; end++) {
                if (end != data.length && data[end] != '\n') continue;
                if (end == start && end == data.length) break;
                require(end > start && end - start <= 262144 && chunks.size() < count);
                JsonNode node = json.readTree(Arrays.copyOfRange(data, start, end));
                schemas.validate(chunkSchema, node);
                scope(node, c, false);
                int ordinal = number(node, "chunkOrdinal");
                require(
                        ordinal == chunks.size()
                                && id(node, "chunkId").equals(allocation.chunkIds().get(ordinal)));
                String content = node.get("content").asText();
                byte[] contentBytes = utf8(content);
                require(
                        contentBytes.length <= 16384
                                && digest(contentBytes).equals(node.get("contentSha256").asText()));
                int from = number(node, "charStart");
                int to = number(node, "charEnd");
                require(
                        to > from
                                && to <= characters
                                && content.equals(
                                        text.substring(
                                                text.offsetByCodePoints(0, from),
                                                text.offsetByCodePoints(0, to))));
                Integer pageStart = nullableInt(node, "pageStart");
                Integer pageEnd = nullableInt(node, "pageEnd");
                require(
                        (pageStart == null && pageEnd == null)
                                || (pageStart != null
                                        && pageEnd != null
                                        && pageEnd >= pageStart
                                        && (pageCount == null || pageEnd <= pageCount)));
                JsonNode anchor = node.get("anchor");
                require(
                        number(anchor, "startChar") == from
                                && number(anchor, "endChar") == to
                                && java.util.Objects.equals(
                                        nullableInt(anchor, "pageStart"), pageStart)
                                && java.util.Objects.equals(nullableInt(anchor, "pageEnd"), pageEnd)
                                && anchor.get("blockType").equals(node.get("blockType")));
                Integer rowStart = nullableInt(anchor, "tableRowStart");
                Integer rowEnd = nullableInt(anchor, "tableRowEnd");
                require(
                        (rowStart == null && rowEnd == null)
                                || (rowStart != null && rowEnd != null && rowEnd >= rowStart));
                if (anchor.get("kind").asText().equals("PDF_PAGE")) require(pageStart != null);
                if (anchor.get("kind").asText().equals("TABLE_ROWS"))
                    require(rowStart != null && node.get("blockType").asText().equals("TABLE"));
                chunks.add(
                        new Chunk(
                                id(node, "chunkId"),
                                c.kbId(),
                                c.documentId(),
                                c.versionId(),
                                c.manifestId(),
                                ordinal,
                                content,
                                node.get("contentSha256").asText(),
                                number(node, "tokenCount"),
                                from,
                                to,
                                pageStart,
                                pageEnd,
                                node.get("headingPath").isNull()
                                        ? null
                                        : node.get("headingPath").asText(),
                                node.get("blockType").asText(),
                                json.writeValueAsString(anchor),
                                node.get("sourceQuality").asText(),
                                Instant.EPOCH));
                start = end + 1;
            }
            require(chunks.size() - first == number(part, "chunkCount"));
        }
        require(chunks.size() == count);
        var signature = new TreeMap<String, Object>();
        signature.put("source", allocation.sourceSha256());
        signature.put("parser", allocation.parserSignature());
        signature.put("chunk", allocation.chunkSignature());
        signature.put("contents", chunks.stream().map(Chunk::contentSha256).toList());
        require(
                digest(json.writeValueAsBytes(signature))
                        .equals(root.get("contentSignature").asText()));
        List<Build> builds = new ArrayList<>();
        Set<String> generations = new HashSet<>();
        Set<ResourceId> buildIds = new HashSet<>();
        require(root.get("indexBuilds").size() == allocation.builds().size());
        for (JsonNode build : root.get("indexBuilds")) {
            ResourceId buildId = id(build, "indexBuildId");
            String generation = build.get("generation").asText();
            require(!generation.isBlank() && generations.add(generation) && buildIds.add(buildId));
            var assigned =
                    allocation.builds().stream()
                            .filter(a -> a.indexBuildId().equals(buildId))
                            .findFirst()
                            .orElseThrow(() -> new BusinessException(ErrorCode.EVIDENCE_INVALID));
            require(
                    assigned.generation().equals(generation)
                            && assigned.embeddingSignature()
                                    .equals(build.get("embeddingSignature").asText())
                            && assigned.dimension() == number(build, "dimension")
                            && assigned.indexedChunks() == count
                            && assigned.checksum() != null
                            && assigned.checksum().matches("[a-f0-9]{64}")
                            && assigned.physicalIndexRef() != null
                            && assigned.physicalIndexRef().matches("[a-z0-9][a-z0-9._-]{0,254}"));
            builds.add(
                    new Build(
                            buildId,
                            c.manifestId(),
                            c.jobId(),
                            generation,
                            c.attempt(),
                            c.fencingToken(),
                            assigned.embeddingSignature(),
                            assigned.dimension(),
                            assigned.physicalIndexRef(),
                            "READY",
                            count,
                            count,
                            assigned.checksum()));
        }
        var diagnostic = json.createObjectNode();
        diagnostic.put("schemaVersion", 1);
        diagnostic.set("indexBuilds", root.get("indexBuilds"));
        var keys = diagnostic.putArray("chunkObjectKeys");
        objectKeys.forEach(keys::add);
        diagnostic.put("pageCount", pageCount == null ? -1 : pageCount);
        diagnostic.put("normalizedCharacters", characters);
        var manifest =
                new Manifest(
                        c.manifestId(),
                        c.versionId(),
                        c.jobId(),
                        c.attempt(),
                        c.fencingToken(),
                        "STAGING",
                        c.manifestObjectKey(),
                        c.manifestSha256(),
                        root.get("contentSignature").asText(),
                        allocation.parserSignature(),
                        allocation.chunkSignature(),
                        count,
                        0,
                        json.writeValueAsString(diagnostic));
        return new ValidatedManifest(manifest, chunks, builds, pageCount, characters);
    }

    private byte[] read(ResourceId tenantId, String key, int maximum) throws java.io.IOException {
        try (InputStream input = objects.open(tenantId, key)) {
            if (input == null) throw new BusinessException(ErrorCode.DEPENDENCY_UNAVAILABLE);
            byte[] value = input.readNBytes(maximum + 1);
            require(value.length <= maximum);
            return value;
        }
    }

    private void scope(JsonNode value, ManifestImport.Command c, boolean manifest) {
        require(
                number(value, "schemaVersion") == 1
                        && id(value, "tenantId").equals(c.tenantId())
                        && id(value, "kbId").equals(c.kbId())
                        && id(value, "documentId").equals(c.documentId())
                        && id(value, "versionId").equals(c.versionId())
                        && id(value, "manifestId").equals(c.manifestId()));
    }

    private static ResourceId id(JsonNode node, String name) {
        return new ResourceId(node.get(name).textValue());
    }

    private static int number(JsonNode node, String name) {
        require(node.get(name).isIntegralNumber() && node.get(name).canConvertToInt());
        return node.get(name).intValue();
    }

    private static long longNumber(JsonNode node, String name) {
        require(node.get(name).isIntegralNumber() && node.get(name).canConvertToLong());
        return node.get(name).longValue();
    }

    private static Integer nullableInt(JsonNode node, String name) {
        return node.get(name).isNull() ? null : number(node, name);
    }

    private static byte[] utf8(String value) throws java.nio.charset.CharacterCodingException {
        ByteBuffer buffer =
                StandardCharsets.UTF_8
                        .newEncoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .encode(java.nio.CharBuffer.wrap(value));
        byte[] bytes = new byte[buffer.remaining()];
        buffer.get(bytes);
        return bytes;
    }

    private static String digest(byte[] value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value));
        } catch (java.security.NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    private static void key(String key, String prefix) {
        require(
                key != null
                        && key.length() <= 512
                        && key.startsWith(prefix)
                        && key.length() > prefix.length()
                        && key.matches("[A-Za-z0-9._/-]+"));
        for (String segment : key.split("/", -1))
            require(!segment.isEmpty() && !segment.equals(".") && !segment.equals(".."));
    }

    private static void require(boolean condition) {
        if (!condition) throw new BusinessException(ErrorCode.EVIDENCE_INVALID);
    }
}
