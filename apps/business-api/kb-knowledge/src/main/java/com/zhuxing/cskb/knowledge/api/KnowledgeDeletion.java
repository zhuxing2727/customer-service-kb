package com.zhuxing.cskb.knowledge.api;

import com.zhuxing.cskb.common.id.ResourceId;
import java.util.List;

/**
 * Trusted deletion-orchestrator API. All operations require the verified tenant execution context.
 */
public interface KnowledgeDeletion {
    enum Scope {
        DOCUMENT,
        KNOWLEDGE_BASE
    }

    record BuildRef(
            ResourceId manifestId,
            ResourceId indexBuildId,
            String generation,
            String physicalIndexRef) {}

    record Snapshot(
            ResourceId kbId,
            List<ResourceId> documentIds,
            List<ResourceId> versionIds,
            List<ResourceId> fileObjectIds,
            List<String> artifactKeys,
            List<BuildRef> builds) {
        public Snapshot {
            documentIds = List.copyOf(documentIds);
            versionIds = List.copyOf(versionIds);
            fileObjectIds = List.copyOf(fileObjectIds);
            artifactKeys = List.copyOf(artifactKeys);
            builds = List.copyOf(builds);
        }
    }

    Snapshot block(
            ResourceId tenantId,
            ResourceId memberId,
            Scope scope,
            ResourceId resourceId,
            long expectedRowVersion,
            ResourceId deletionRequestId);

    /** Caller must first validate the independent ledger record and its tenant/resource binding. */
    Snapshot replayBlock(
            ResourceId tenantId, Scope scope, ResourceId resourceId, ResourceId deletionRequestId);

    Snapshot snapshot(ResourceId tenantId, Scope scope, ResourceId resourceId);

    void maskOwnedContent(ResourceId tenantId, Scope scope, ResourceId resourceId);

    boolean verifyMasked(ResourceId tenantId, Scope scope, ResourceId resourceId);

    /** Call only after ingestion verifies every external storage/search/ledger step. */
    void tombstone(ResourceId tenantId, Scope scope, ResourceId resourceId);
}
