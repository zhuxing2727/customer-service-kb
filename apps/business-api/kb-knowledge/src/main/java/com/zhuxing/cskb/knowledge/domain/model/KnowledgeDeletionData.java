package com.zhuxing.cskb.knowledge.domain.model;

import com.zhuxing.cskb.common.id.ResourceId;
import java.util.List;

public final class KnowledgeDeletionData {
    private KnowledgeDeletionData() {}

    public enum Scope {
        DOCUMENT,
        KNOWLEDGE_BASE
    }

    public record Control(
            ResourceId kbId, String state, long rowVersion, String deletionRequestId) {}

    public record BuildRef(
            ResourceId manifestId,
            ResourceId indexBuildId,
            String generation,
            String physicalIndexRef) {}

    public record Snapshot(
            ResourceId kbId,
            List<ResourceId> documentIds,
            List<ResourceId> versionIds,
            List<ResourceId> fileObjectIds,
            List<String> artifactKeys,
            List<BuildRef> builds) {}
}
