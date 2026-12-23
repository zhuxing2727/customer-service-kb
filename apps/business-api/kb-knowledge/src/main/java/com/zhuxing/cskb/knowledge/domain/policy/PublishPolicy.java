package com.zhuxing.cskb.knowledge.domain.policy;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.knowledge.domain.model.DocumentData.*;

/**
 * Publication eligibility for the requested version; persistence owns the atomic pointer switch.
 */
public class PublishPolicy {
    public void requirePublishable(
            Document document,
            Version version,
            Manifest manifest,
            TenantState tenant,
            boolean currentBuildReady,
            boolean targetBuildReady,
            boolean degradedQuality,
            long expectedRowVersion) {
        require(
                document != null && version != null && tenant != null,
                ErrorCode.RESOURCE_UNAVAILABLE);
        require(document.id().equals(version.documentId()), ErrorCode.RESOURCE_UNAVAILABLE);
        require(manifest != null, ErrorCode.RESOURCE_UNAVAILABLE);
        require(version.id().equals(manifest.versionId()), ErrorCode.RESOURCE_UNAVAILABLE);
        require(document.rowVersion() == expectedRowVersion, ErrorCode.VERSION_CONFLICT);
        require(!tenant.frozen(), ErrorCode.MIGRATION_FROZEN);
        require(
                "DRAFT".equals(document.state())
                        || "ACTIVE".equals(document.state())
                        || "ARCHIVED".equals(document.state()),
                ErrorCode.VERSION_CONFLICT);
        require("INDEX_READY".equals(version.processingStatus()), ErrorCode.VERSION_CONFLICT);
        require(manifest.id().equals(version.activeManifestId()), ErrorCode.EVIDENCE_INVALID);
        require(
                "ACTIVE".equals(manifest.status())
                        && manifest.chunkCount() > 0
                        && manifest.importedChunkCount() == manifest.chunkCount()
                        && version.chunkCount() != null
                        && version.chunkCount() == manifest.chunkCount(),
                ErrorCode.EVIDENCE_INVALID);
        require(
                tenant.generation() != null
                        && !tenant.generation().isBlank()
                        && currentBuildReady
                        && (tenant.targetGeneration() == null || targetBuildReady),
                ErrorCode.EVIDENCE_INVALID);
        // The publication request has no quality acknowledgement field; degraded input stays
        // ineligible until a separate, explicit acknowledgement contract exists.
        require(!degradedQuality, ErrorCode.EVIDENCE_INVALID);
    }

    private static void require(boolean condition, ErrorCode code) {
        if (!condition) {
            throw new BusinessException(code);
        }
    }
}
