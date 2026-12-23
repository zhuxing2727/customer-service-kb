package com.zhuxing.cskb.knowledge.domain.model;

import com.zhuxing.cskb.common.id.ResourceId;

public record KbMembership(
        ResourceId tenantId,
        ResourceId knowledgeBaseId,
        ResourceId memberId,
        KbRole role,
        long rowVersion) {}
