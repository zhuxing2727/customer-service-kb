package com.zhuxing.cskb.knowledge.api;

import com.zhuxing.cskb.common.id.ResourceId;
import java.util.List;

/** Database-only final activation; the caller must join its job completion transaction. */
public interface BuildActivation {
    record Command(
            ResourceId tenantId,
            ResourceId kbId,
            ResourceId documentId,
            ResourceId versionId,
            ResourceId manifestId,
            ResourceId jobId,
            int attempt,
            long fencingToken,
            List<ResourceId> indexBuildIds,
            boolean reembed) {
        public Command {
            indexBuildIds = List.copyOf(indexBuildIds);
        }
    }

    void activate(Command command);

    boolean generationReady(ResourceId tenantId, String generation);
}
