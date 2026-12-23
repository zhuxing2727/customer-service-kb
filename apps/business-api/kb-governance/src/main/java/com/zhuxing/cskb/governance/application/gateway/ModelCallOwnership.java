package com.zhuxing.cskb.governance.application.gateway;

import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.id.ResourceId;

/** Verify owning job/turn and its current tenant; return the original billed member if any. */
public interface ModelCallOwnership {
    ResourceId requireOwner(TenantContext context, ResourceId turnId, ResourceId jobId);

    /** Verify the exact embedding profile against the owning job's durable allocation. */
    default boolean assignedEmbeddingProfile(
            TenantContext context,
            ResourceId turnId,
            ResourceId jobId,
            ResourceId profileId,
            int revision,
            String signature) {
        return false;
    }
}
