package com.zhuxing.cskb.knowledge.domain.policy;

import com.zhuxing.cskb.knowledge.domain.model.KbRole;

public final class KbRolePolicy {
    public boolean permits(KbRole role, KbRole.Capability capability) {
        return role.permits(capability);
    }
}
