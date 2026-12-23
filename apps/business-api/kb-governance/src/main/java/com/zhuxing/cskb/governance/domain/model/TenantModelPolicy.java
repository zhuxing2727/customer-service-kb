package com.zhuxing.cskb.governance.domain.model;

public record TenantModelPolicy(
        String id,
        String defaultChatProfileId,
        String defaultRerankProfileId,
        String activeEmbeddingProfileId,
        long modelPolicyRevision) {}
