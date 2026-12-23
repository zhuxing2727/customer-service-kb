package com.zhuxing.cskb.knowledge.api;

import com.zhuxing.cskb.common.id.ResourceId;

/** Called after ingestion has accepted the result and acquired its Java validation lease. */
public interface ManifestImport {
    record Command(
            ResourceId tenantId,
            ResourceId kbId,
            ResourceId documentId,
            ResourceId versionId,
            ResourceId jobId,
            ResourceId manifestId,
            int attempt,
            long fencingToken,
            String manifestObjectKey,
            String manifestSha256) {}

    record Imported(ResourceId manifestId, int chunkCount, boolean alreadyImported) {}

    Imported importManifest(Command command);
}
