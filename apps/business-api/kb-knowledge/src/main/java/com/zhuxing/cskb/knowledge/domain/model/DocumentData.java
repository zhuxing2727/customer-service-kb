package com.zhuxing.cskb.knowledge.domain.model;

import com.zhuxing.cskb.common.id.ResourceId;
import java.time.Instant;
import java.util.List;

public final class DocumentData {
    private DocumentData() {}

    public record Document(
            ResourceId id,
            ResourceId kbId,
            String title,
            String state,
            ResourceId publishedVersionId,
            long rowVersion,
            int nextVersionNo,
            Instant createdAt) {}

    public record Version(
            ResourceId id,
            ResourceId documentId,
            ResourceId fileObjectId,
            int versionNo,
            String processingStatus,
            ResourceId activeManifestId,
            ResourceId currentJobId,
            String parserProfile,
            String chunkProfile,
            String sourceSha256,
            Integer pageCount,
            Integer chunkCount,
            String failureCode,
            Instant createdAt) {}

    public record Chunk(
            ResourceId id,
            ResourceId kbId,
            ResourceId documentId,
            ResourceId versionId,
            ResourceId manifestId,
            int chunkOrdinal,
            String content,
            String contentSha256,
            int tokenCount,
            int charStart,
            int charEnd,
            Integer pageStart,
            Integer pageEnd,
            String headingPath,
            String blockType,
            String anchorJson,
            String sourceQuality,
            Instant createdAt) {}

    public record TenantState(
            String generation,
            String targetGeneration,
            long authzEpoch,
            long contentEpoch,
            boolean frozen) {}

    public record Manifest(
            ResourceId id,
            ResourceId versionId,
            ResourceId jobId,
            int attempt,
            long fencingToken,
            String status,
            String objectKey,
            String sha256,
            String contentSignature,
            String parserSignature,
            String chunkSignature,
            int chunkCount,
            int importedChunkCount,
            String indexTargetsJson) {}

    public record Build(
            ResourceId id,
            ResourceId manifestId,
            ResourceId jobId,
            String generation,
            int attempt,
            long fencingToken,
            String embeddingSignature,
            int dimension,
            String physicalIndexRef,
            String status,
            int expectedChunks,
            int indexedChunks,
            String checksum) {}

    public record PageRequest(
            Instant afterCreatedAt,
            String afterId,
            Instant upperCreatedAt,
            String upperId,
            int limit) {}

    public record CursorRow(ResourceId id, Instant createdAt) {}

    public record EvidenceTuple(
            ResourceId kbId,
            ResourceId documentId,
            ResourceId versionId,
            ResourceId manifestId,
            ResourceId indexBuildId,
            ResourceId chunkId) {}

    public record Evidence(EvidenceTuple source, String title, Chunk chunk) {}

    public record ValidatedManifest(
            Manifest manifest,
            List<Chunk> chunks,
            List<Build> builds,
            Integer pageCount,
            long normalizedCharacters) {
        public ValidatedManifest {
            chunks = List.copyOf(chunks);
            builds = List.copyOf(builds);
        }
    }
}
