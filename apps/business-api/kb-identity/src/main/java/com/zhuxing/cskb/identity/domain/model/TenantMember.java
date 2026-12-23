package com.zhuxing.cskb.identity.domain.model;

import com.zhuxing.cskb.common.id.ResourceId;
import java.time.Instant;

public record TenantMember(
        ResourceId id,
        ResourceId userId,
        String loginName,
        String displayName,
        String status,
        long version,
        Instant createdAt) {}
