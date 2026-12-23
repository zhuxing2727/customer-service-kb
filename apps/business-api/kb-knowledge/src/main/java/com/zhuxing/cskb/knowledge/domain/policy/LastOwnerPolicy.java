package com.zhuxing.cskb.knowledge.domain.policy;

import com.zhuxing.cskb.knowledge.domain.model.KbRole;

/** Protects the final active Owner when a member role changes. */
public final class LastOwnerPolicy {
    public boolean allowsChange(KbRole currentRole, KbRole nextRole, int activeOwnerCount) {
        if (currentRole != KbRole.OWNER || nextRole == KbRole.OWNER) {
            return true;
        }
        return activeOwnerCount > 1;
    }
}
