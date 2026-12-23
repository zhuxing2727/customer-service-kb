package com.zhuxing.cskb.knowledge.api;

import com.zhuxing.cskb.common.id.ResourceId;
import java.io.InputStream;
import java.util.List;

public interface DocumentOperations {
    record UploadedVersion(ResourceId documentId, ResourceId versionId, int versionNo) {}

    record RegisterUpload(
            ResourceId tenantId,
            ResourceId memberId,
            ResourceId kbId,
            ResourceId fileObjectId,
            ResourceId documentId,
            String title,
            String sourceSha256,
            String parserProfile,
            String chunkProfile) {}

    record Document(
            ResourceId documentId,
            ResourceId kbId,
            String title,
            String state,
            ResourceId publishedVersionId,
            long rowVersion) {}

    record Version(
            ResourceId versionId,
            ResourceId documentId,
            int versionNo,
            String processingStatus,
            ResourceId activeManifestId,
            Integer pageCount,
            Integer chunkCount,
            String failureCode) {}

    record Location(
            Integer pageStart, Integer pageEnd, String headingPath, int charStart, int charEnd) {}

    record Chunk(
            ResourceId chunkId,
            int chunkOrdinal,
            String content,
            String contentSha256,
            Location location) {}

    record Page<T>(List<T> items, String nextCursor) {
        public Page {
            items = List.copyOf(items);
        }
    }

    record Change(String title, String state, long rowVersion) {}

    record Published(ResourceId documentId, ResourceId versionId, long rowVersion) {}

    record Download(String filename, String contentType, long size, InputStream body) {}

    UploadedVersion registerUploadedVersion(RegisterUpload command);

    Page<Document> list(
            ResourceId tenantId,
            ResourceId memberId,
            ResourceId kbId,
            String status,
            String keyword,
            String cursor);

    Document detail(ResourceId tenantId, ResourceId memberId, ResourceId documentId);

    Page<Version> versions(
            ResourceId tenantId, ResourceId memberId, ResourceId documentId, String cursor);

    Version version(
            ResourceId tenantId, ResourceId memberId, ResourceId documentId, ResourceId versionId);

    Page<Chunk> chunks(
            ResourceId tenantId,
            ResourceId memberId,
            ResourceId documentId,
            ResourceId versionId,
            String cursor);

    Download download(
            ResourceId tenantId, ResourceId memberId, ResourceId documentId, ResourceId versionId);

    Document change(
            ResourceId tenantId, ResourceId memberId, ResourceId documentId, Change command);

    Published publish(
            ResourceId tenantId,
            ResourceId memberId,
            ResourceId documentId,
            ResourceId versionId,
            long expectedRowVersion,
            String idempotencyKey);

    void attachCurrentJob(
            ResourceId tenantId, ResourceId documentId, ResourceId versionId, ResourceId jobId);
}
