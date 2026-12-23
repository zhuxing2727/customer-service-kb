package com.zhuxing.cskb.knowledge.application.gateway;

import com.zhuxing.cskb.common.id.ResourceId;
import java.util.function.Supplier;

public interface DocumentMutationGateway {
    /**
     * Owns idempotency transaction; stores only scoped resource mapping, then caller reauthorizes.
     */
    ResourceId publication(
            ResourceId tenantId,
            ResourceId memberId,
            ResourceId documentId,
            ResourceId versionId,
            long expectedRowVersion,
            String key,
            Supplier<ResourceId> work);

    /**
     * Joins the current database transaction for audit. Ingestion owns contracted ingest/cleanup
     * Outbox events.
     */
    void changed(ResourceId tenantId, ResourceId memberId, ResourceId documentId, String action);
}
