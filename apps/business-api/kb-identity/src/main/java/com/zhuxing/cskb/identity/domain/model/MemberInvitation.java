package com.zhuxing.cskb.identity.domain.model;

import com.zhuxing.cskb.common.id.ResourceId;
import java.time.Instant;

public record MemberInvitation(
        ResourceId tenantId, ResourceId memberId, ResourceId userId, Instant expiresAt) {}
