package com.zhuxing.cskb.conversation.api;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.id.ResourceId;

/** Trusted deletion/revocation control API, not an unauthenticated browser entry point. */
public interface ConversationRetention {
    void restrictDocument(ExecutionContext context, ResourceId documentId);

    void restrictKnowledgeBase(ExecutionContext context, ResourceId kbId);

    void deleteDocumentContent(ExecutionContext context, ResourceId documentId);

    void deleteKnowledgeBaseContent(ExecutionContext context, ResourceId kbId);

    void blockChat(ExecutionContext context, ResourceId sessionId);

    void deleteChatContent(ExecutionContext context, ResourceId sessionId);

    boolean documentContentAbsent(ExecutionContext context, ResourceId documentId);

    boolean knowledgeBaseContentAbsent(ExecutionContext context, ResourceId kbId);

    boolean chatContentAbsent(ExecutionContext context, ResourceId sessionId);
}
