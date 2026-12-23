package com.zhuxing.cskb.governance.infrastructure.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.common.error.*;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.governance.application.gateway.ApprovedModelCatalog;
import java.math.BigDecimal;
import java.util.*;

/** Controlled non-secret deployment catalog. Tenant HTTP writes cannot modify this catalog. */
public final class DeploymentApprovedModelCatalog implements ApprovedModelCatalog {
    public record Entry(
            String tenantId,
            String profileId,
            int revision,
            String configSignature,
            String modelType,
            Integer dimension,
            String currency,
            BigDecimal inputPerMillion,
            BigDecimal outputPerMillion,
            String pricingRevision) {}

    private final Map<String, Approval> approvals;

    public DeploymentApprovedModelCatalog(String config) {
        try {
            if (config == null || config.length() > 262144) {
                throw new IllegalArgumentException();
            }
            Entry[] entries = new ObjectMapper().readValue(config, Entry[].class);
            var result = new HashMap<String, Approval>();
            for (Entry e : entries) {
                new ResourceId(e.tenantId());
                new ResourceId(e.profileId());
                if (e.revision() <= 0
                        || e.configSignature() == null
                        || !e.configSignature().matches("[a-f0-9]{64}")
                        || !Set.of("CHAT", "EMBEDDING", "RERANK").contains(e.modelType())
                        || e.currency() == null
                        || !e.currency().matches("[A-Z]{3}")
                        || e.pricingRevision() == null
                        || !e.pricingRevision().matches("[A-Za-z0-9_.:-]{1,128}")
                        || e.inputPerMillion() == null
                        || e.outputPerMillion() == null
                        || e.inputPerMillion().signum() < 0
                        || e.outputPerMillion().signum() < 0
                        || "EMBEDDING".equals(e.modelType())
                                && (e.dimension() == null || e.dimension() <= 0)
                        || !"EMBEDDING".equals(e.modelType()) && e.dimension() != null) {
                    throw new IllegalArgumentException();
                }
                var approval =
                        new Approval(
                                e.configSignature(),
                                e.modelType(),
                                e.dimension(),
                                e.currency(),
                                e.inputPerMillion(),
                                e.outputPerMillion(),
                                e.pricingRevision());
                if (result.put(key(e.tenantId(), e.profileId(), e.revision()), approval) != null) {
                    throw new IllegalArgumentException();
                }
            }
            this.approvals = Map.copyOf(result);
        } catch (Exception error) {
            throw new IllegalArgumentException("INVALID_APPROVED_MODEL_CATALOG");
        }
    }

    public Approval requireApproved(ResourceId tenantId, ResourceId profileId, int revision) {
        var approval = approvals.get(key(tenantId.value(), profileId.value(), revision));
        if (approval == null) {
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        }
        return approval;
    }

    private static String key(String tenant, String profile, int revision) {
        return tenant + ":" + profile + ":" + revision;
    }
}
