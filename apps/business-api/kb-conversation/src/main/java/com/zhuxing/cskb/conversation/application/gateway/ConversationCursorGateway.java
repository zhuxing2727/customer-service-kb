package com.zhuxing.cskb.conversation.application.gateway;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.common.pagination.CursorWindow;
import java.time.Instant;

public interface ConversationCursorGateway {
    CursorWindow decode(ExecutionContext context, String route, String cursor);

    String encode(
            ExecutionContext context,
            String route,
            CursorWindow previous,
            Instant time,
            ResourceId id);
}
