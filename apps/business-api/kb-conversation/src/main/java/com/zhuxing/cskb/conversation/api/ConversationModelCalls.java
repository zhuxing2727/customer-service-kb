package com.zhuxing.cskb.conversation.api;

import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.id.ResourceId;

public interface ConversationModelCalls {
    /**
     * Returns the persisted billable member. Service contexts may have memberId=null. Tombstones
     * remain valid ownership facts for late usage settlement; dispatch checks liveness separately.
     */
    ResourceId requireModelCallOwner(TenantContext context, ResourceId turnId);
}
