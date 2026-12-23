package com.zhuxing.cskb.ingestion.application.service;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.ingestion.domain.model.IngestJob;
import java.util.HashSet;
import java.util.List;

/** Builds durable commands and compares untrusted result declarations to the allocated snapshot. */
final class IngestionEventPayloads {
    private IngestionEventPayloads() {}

    static ObjectNode command(IngestJob job, IngestionJson json) {
        var input = json.object(job.inputSnapshotJson);
        var payload =
                json.fresh()
                        .put("jobId", job.id)
                        .put("jobType", job.jobType)
                        .put("documentId", job.documentId)
                        .put("versionId", job.versionId)
                        .put("kbId", input.path("kbId").asText())
                        .put("attempt", job.attempt)
                        .put("fencingToken", job.fencingToken);
        for (String field : List.of("parserSignature", "chunkSignature")) {
            if (!input.hasNonNull(field)) invalid();
            payload.set(field, input.path(field));
        }
        payload.set("indexBuildAllocations", workerAllocations(input, json));
        var generations = payload.putArray("targetGenerations");
        for (var build : input.path("indexBuildAllocations")) {
            generations.add(build.path("generation").asText());
        }
        if (generations.isEmpty() || generations.size() > 2) invalid();
        if ("INGEST".equals(job.jobType)) {
            if (!input.path("source").hasNonNull("objectKey")) invalid();
            var source = ((ObjectNode) input.path("source")).deepCopy();
            source.remove(List.of("bucket", "url", "expiresAt"));
            payload.set("inputObject", source);
        } else {
            payload.put("manifestId", input.path("manifestId").asText());
            if (!input.hasNonNull("chunkArtifact")) invalid();
            payload.set("chunkArtifact", input.path("chunkArtifact"));
        }
        return payload;
    }

    static com.fasterxml.jackson.databind.node.ArrayNode workerAllocations(
            ObjectNode input, IngestionJson json) {
        var source = input.path("indexBuildAllocations");
        if (!source.isArray() || source.isEmpty() || source.size() > 2) invalid();
        var projected = json.fresh().putArray("allocations");
        for (var allocation : source) {
            if (!allocation.isObject()) invalid();
            var target = projected.addObject();
            for (String field :
                    List.of("generation", "indexBuildId", "embeddingSignature", "dimension")) {
                if (!allocation.hasNonNull(field)) invalid();
                target.set(field, allocation.get(field));
            }
            for (String field : List.of("physicalIndexRef", "physicalIndex")) {
                if (allocation.hasNonNull(field)) target.set(field, allocation.get(field));
            }
        }
        return projected;
    }

    static void validateCompletion(IngestJob job, ObjectNode input, ObjectNode result) {
        if (!result.path("jobType").asText().equals(job.jobType)
                || !result.path("chunkCount").isIntegralNumber()
                || !result.path("sourceByteLength").isIntegralNumber()) invalid();
        int chunks = result.path("chunkCount").asInt(-1);
        if (chunks < 0
                || chunks > 2000
                || !input.path("chunkIds").isArray()
                || input.path("chunkIds").size() != chunks) invalid();
        if ("INGEST".equals(job.jobType)
                && result.path("sourceByteLength").asLong(-1)
                        != input.path("source").path("byteLength").asLong(-2)) invalid();
        var object = result.path("manifestObject");
        String prefix = input.path("artifactsWriteScope").asText();
        if (!prefix.startsWith("artifacts/" + job.tenantId + "/" + job.versionId + "/")
                || !prefix.endsWith("/")
                || !object.path("objectKey").asText().startsWith(prefix)
                || object.path("objectKey").asText().contains("..")
                || !object.path("sha256").asText().matches("[a-f0-9]{64}")
                || !object.path("sha256").asText().equals(result.path("manifestSha256").asText())
                || !object.path("byteLength").isIntegralNumber()
                || object.path("byteLength").asLong() < 1
                || object.path("byteLength").asLong() > 32L * 1024 * 1024) invalid();
        var allocated = input.path("indexBuildAllocations");
        var ready = result.path("readyIndexBuilds");
        if (!allocated.isArray()
                || !ready.isArray()
                || allocated.isEmpty()
                || allocated.size() > 2
                || ready.size() != allocated.size()) invalid();
        var seen = new HashSet<String>();
        for (var build : ready) {
            String id = build.path("indexBuildId").asText();
            if (!seen.add(id)) invalid();
            var expected =
                    java.util.stream.StreamSupport.stream(allocated.spliterator(), false)
                            .filter(a -> id.equals(a.path("indexBuildId").asText()))
                            .findFirst()
                            .orElseThrow(() -> new BusinessException(ErrorCode.EVIDENCE_INVALID));
            for (String field :
                    List.of("generation", "indexBuildId", "embeddingSignature", "dimension")) {
                if (!build.path(field).equals(expected.path(field))) invalid();
            }
            if (!build.path("expectedChunks").isIntegralNumber()
                    || !build.path("indexedChunks").isIntegralNumber()
                    || build.path("expectedChunks").asInt(-1) != chunks
                    || build.path("indexedChunks").asInt(-1) != chunks
                    || !build.path("checksum").asText().matches("[a-f0-9]{64}")) invalid();
        }
        var calls = result.path("callIds");
        if (!calls.isArray() || calls.size() > 100) invalid();
        var callIds = new HashSet<String>();
        for (var call : calls) {
            if (!call.isTextual()
                    || !call.asText().matches("[A-Za-z0-9._:-]{8,64}")
                    || !callIds.add(call.asText())) invalid();
        }
    }

    private static void invalid() {
        throw new BusinessException(ErrorCode.EVIDENCE_INVALID);
    }
}
