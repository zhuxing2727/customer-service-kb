package com.zhuxing.cskb.identity.application.gateway;

import com.zhuxing.cskb.common.id.ResourceId;

public interface IdentityAuditGateway {
    void memberChanged(ResourceId tenant, ResourceId actor, ResourceId member, String action);

    void invitationAccepted(ResourceId tenant, ResourceId member);
}
