package com.zhuxing.cskb.knowledge.application.gateway;

import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.knowledge.api.DocumentOperations;

/**
 * Ingestion adapter must validate durable file ownership and VERIFIED state; no network under
 * locks.
 */
public interface DocumentFileGateway {
    void requireVerified(
            ResourceId tenantId, ResourceId kbId, ResourceId fileObjectId, String sourceSha256);

    DocumentOperations.Download open(ResourceId tenantId, ResourceId kbId, ResourceId fileObjectId);
}
