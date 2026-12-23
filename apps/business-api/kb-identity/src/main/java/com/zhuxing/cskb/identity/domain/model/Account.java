package com.zhuxing.cskb.identity.domain.model;

import com.zhuxing.cskb.common.id.ResourceId;

public record Account(
        ResourceId id,
        String loginName,
        String displayName,
        String passwordHash,
        String status,
        long authVersion,
        boolean passwordChangeRequired) {
    @Override
    public String toString() {
        return "Account[credentials=REDACTED]";
    }
}
