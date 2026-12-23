package com.zhuxing.cskb.ingestion.api;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.id.ResourceId;
import java.io.InputStream;
import java.util.List;

/**
 * Scoped durable file/job facts for boot adapters; never exposes domain objects or repositories.
 */
public interface IngestionArtifacts {
    record VerifiedFile(
            ResourceId fileObjectId,
            ResourceId kbId,
            String filename,
            String contentType,
            long byteLength,
            String sha256) {}

    record FileContent(VerifiedFile file, InputStream body) {}

    record ValidationRequest(
            ResourceId kbId,
            ResourceId documentId,
            ResourceId versionId,
            ResourceId jobId,
            ResourceId manifestId,
            int attempt,
            long fencingToken,
            String manifestObjectKey,
            String manifestSha256) {}

    record Build(
            ResourceId indexBuildId,
            String generation,
            String embeddingSignature,
            int dimension,
            String physicalIndexRef,
            int indexedChunks,
            String checksum) {}

    record ValidatingSnapshot(
            String sourceSha256,
            String parserSignature,
            String chunkSignature,
            List<ResourceId> chunkIds,
            List<Build> builds) {
        public ValidatingSnapshot {
            chunkIds = List.copyOf(chunkIds);
            builds = List.copyOf(builds);
        }
    }

    VerifiedFile requireVerified(
            ExecutionContext context,
            ResourceId kbId,
            ResourceId fileObjectId,
            String expectedSha256);

    FileContent openVerified(ExecutionContext context, ResourceId kbId, ResourceId fileObjectId);

    ValidatingSnapshot requireValidating(
            ExecutionContext context, ValidationRequest request, boolean forUpdate);

    /** Durable job/file snapshot only; contains pinned object references, never signed URLs. */
    String requireAttemptSource(
            ExecutionContext context,
            ResourceId jobId,
            ResourceId documentId,
            ResourceId versionId,
            ResourceId fileObjectId,
            String jobType,
            int attempt,
            long fence);

    /** Database-only lookup of verified immutable rebuild references for a succeeded INGEST. */
    String requireRebuildArtifacts(
            ExecutionContext context, ResourceId versionId, ResourceId manifestId);

    boolean rebuildPending(ExecutionContext context, ResourceId manifestId, String generation);

    /** Verifies and seals the chunk aggregate outside a transaction, then durably records it. */
    void materializeRebuildArtifacts(ExecutionContext context, ResourceId jobId);
}
