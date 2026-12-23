package com.zhuxing.cskb.knowledge.api;

import com.zhuxing.cskb.common.id.ResourceId;
import java.util.List;

/**
 * Every candidate tuple and every saved prompt dependency is checked against primary database
 * facts.
 */
public interface PublishedEvidence {
    record Candidate(
            ResourceId kbId,
            ResourceId documentId,
            ResourceId versionId,
            ResourceId manifestId,
            ResourceId indexBuildId,
            ResourceId chunkId) {}

    record Evidence(
            Candidate source,
            String title,
            String content,
            String contentSha256,
            int tokenCount,
            int chunkOrdinal,
            DocumentOperations.Location location) {}

    record Snapshot(String generation, long authzEpoch, long contentEpoch) {}

    Snapshot snapshot(ResourceId tenantId, ResourceId memberId);

    List<Evidence> authorize(
            ResourceId tenantId,
            ResourceId memberId,
            String generation,
            List<Candidate> candidates);

    /**
     * Current ACL and full immutable source tuples; publication/generation may since have changed.
     */
    List<Evidence> authorizeHistorical(
            ResourceId tenantId, ResourceId memberId, List<Candidate> sources);

    boolean revalidateAll(
            ResourceId tenantId,
            ResourceId memberId,
            String generation,
            List<Candidate> fullDependencies);
}
