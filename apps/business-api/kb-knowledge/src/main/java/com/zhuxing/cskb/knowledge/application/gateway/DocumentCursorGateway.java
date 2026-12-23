package com.zhuxing.cskb.knowledge.application.gateway;

import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.common.pagination.CursorPosition;

public interface DocumentCursorGateway {
    record Window(CursorPosition after, CursorPosition upper) {}

    Window open(
            ResourceId tenantId,
            ResourceId memberId,
            String query,
            String token,
            CursorPosition upper);

    String next(
            ResourceId tenantId,
            ResourceId memberId,
            String query,
            CursorPosition after,
            CursorPosition upper);
}
