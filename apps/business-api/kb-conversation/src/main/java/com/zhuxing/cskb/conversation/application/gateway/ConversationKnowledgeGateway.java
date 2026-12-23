package com.zhuxing.cskb.conversation.application.gateway;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.conversation.api.ConversationSource;
import java.util.List;

public interface ConversationKnowledgeGateway {
    void verifyMember(ExecutionContext context);

    record Snapshot(
            long authzEpoch,
            String generation,
            String embeddingProfileSignature,
            boolean publishedKnowledge) {}

    /** Verifies active membership and all KBs, including H1; pins tenant generation. */
    Snapshot snapshot(ExecutionContext context, List<ResourceId> kbIds);

    /** Knowledge implements H5 and returns only database text for approved candidates. */
    List<ConversationSource> approve(
            ExecutionContext context,
            List<ResourceId> kbIds,
            String generation,
            List<RetrievalGateway.Candidate> candidates);

    /** Rechecks ALL sources, not just citations. Current mode also checks publication/build. */
    boolean recheck(ExecutionContext context, List<ConversationSource> sources, boolean historical);

    ConversationSource read(
            ExecutionContext context, ConversationSource source, boolean historical);
}
