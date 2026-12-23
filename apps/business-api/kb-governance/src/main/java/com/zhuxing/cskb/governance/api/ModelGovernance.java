package com.zhuxing.cskb.governance.api;

import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.id.ResourceId;
import java.util.List;

public interface ModelGovernance {
    record Profile(
            ResourceId profileId,
            String name,
            String modelType,
            String providerCode,
            String modelName,
            int profileRevision,
            int maxInputTokens,
            Integer maxOutputTokens,
            Integer embeddingDimension,
            String configSignature) {}

    record Policy(
            ResourceId chatProfileId,
            ResourceId rerankProfileId,
            long revision,
            boolean rewriteEnabled,
            boolean rerankEnabled) {}

    record PolicyUpdate(ResourceId chatProfileId, ResourceId rerankProfileId, long revision) {}

    List<Profile> profiles(TenantContext context);

    Policy policy(TenantContext context);

    Policy updatePolicy(TenantContext context, PolicyUpdate update);

    /** Approved ACTIVE embedding target; does not require the current policy selection. */
    Profile requireEmbeddingProfile(TenantContext context, ResourceId profileId);

    Profile requireProfile(
            TenantContext context,
            ResourceId profileId,
            int revision,
            String signature,
            String purpose);
}
