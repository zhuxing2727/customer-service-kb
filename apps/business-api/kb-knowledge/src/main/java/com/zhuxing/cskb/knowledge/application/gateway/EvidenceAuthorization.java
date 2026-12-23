package com.zhuxing.cskb.knowledge.application.gateway;

import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.knowledge.api.KbAccess;
import com.zhuxing.cskb.knowledge.api.KbCapability;

/** Read-only authorization contract over verified tenant, member, and KB identifiers. */
public interface EvidenceAuthorization {
    KbAccess requireKbRole(
            ResourceId tenantId,
            ResourceId memberId,
            ResourceId kbId,
            KbCapability minimumCapability);
}
