package com.zhuxing.cskb.knowledge.application.gateway;

import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.knowledge.api.ManifestImport;
import java.util.List;

public interface ManifestJobGateway {
    record BuildAllocation(
            ResourceId indexBuildId,
            String generation,
            String embeddingSignature,
            int dimension,
            String physicalIndexRef,
            int indexedChunks,
            String checksum) {}

    record Allocation(
            String sourceSha256,
            String parserSignature,
            String chunkSignature,
            List<ResourceId> chunkIds,
            List<BuildAllocation> builds) {
        public Allocation {
            chunkIds = List.copyOf(chunkIds);
            builds = List.copyOf(builds);
        }
    }

    /** Re-read durable VALIDATING lease, current attempt/fence and complete scoped job snapshot. */
    Allocation requireValidating(ManifestImport.Command command, boolean forUpdate);
}
