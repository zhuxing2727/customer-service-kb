package com.zhuxing.cskb.conversation.domain.repository;

import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.conversation.domain.model.ConversationModels.Turn;
import java.util.List;

public interface ConversationRetentionRepository {
    List<Turn> affected(
            ResourceId tenant, String kind, ResourceId resource, ResourceId after, int limit);

    void restrict(ResourceId tenant, ResourceId turn, boolean deleted);

    void redact(ResourceId tenant, ResourceId turn, boolean includeUser);

    void blockChat(ResourceId tenant, ResourceId session);

    void tombstoneChat(ResourceId tenant, ResourceId session);

    boolean absent(ResourceId tenant, String kind, ResourceId resource);
}
