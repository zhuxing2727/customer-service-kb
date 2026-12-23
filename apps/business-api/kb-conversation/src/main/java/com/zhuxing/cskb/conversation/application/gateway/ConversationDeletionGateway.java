package com.zhuxing.cskb.conversation.application.gateway;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.id.ResourceId;

public interface ConversationDeletionGateway {
    /** Joins caller transaction: durable CHAT deletion intent, ledger steps and Outbox. */
    ResourceId accept(ExecutionContext context, ResourceId sessionId);
}
