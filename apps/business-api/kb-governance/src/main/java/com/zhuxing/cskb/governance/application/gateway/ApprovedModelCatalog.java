package com.zhuxing.cskb.governance.application.gateway;

import com.zhuxing.cskb.common.id.ResourceId;
import java.math.BigDecimal;

/** Deployment controlled pricing, routes and approval. No tenant request can define these. */
public interface ApprovedModelCatalog {
    record Approval(
            String configSignature,
            String modelType,
            Integer dimension,
            String currency,
            BigDecimal inputPerMillion,
            BigDecimal outputPerMillion,
            String pricingRevision) {}

    Approval requireApproved(ResourceId tenantId, ResourceId profileId, int revision);
}
