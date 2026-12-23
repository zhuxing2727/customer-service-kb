package com.zhuxing.cskb.conversation.infrastructure.persistence.repository;

import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.conversation.domain.model.ConversationModels.Turn;
import com.zhuxing.cskb.conversation.domain.repository.*;
import com.zhuxing.cskb.conversation.infrastructure.persistence.mapper.ConversationRetentionMapper;
import java.util.List;

public final class MybatisConversationRetentionRepository
        implements ConversationRetentionRepository {
    private final ConversationRetentionMapper mapper;
    private final ConversationRepository repository;

    public MybatisConversationRetentionRepository(
            ConversationRetentionMapper mapper, ConversationRepository repository) {
        this.mapper = mapper;
        this.repository = repository;
    }

    @Override
    public List<Turn> affected(
            ResourceId tenant, String kind, ResourceId resource, ResourceId after, int limit) {
        return mapper
                .affected(
                        tenant.value(),
                        kind,
                        resource.value(),
                        after == null ? null : after.value(),
                        limit)
                .stream()
                .map(r -> repository.turn(tenant, new ResourceId(r.id), false))
                .toList();
    }

    @Override
    public void restrict(ResourceId tenant, ResourceId turn, boolean deleted) {
        mapper.restrict(tenant.value(), turn.value(), deleted ? "SOURCE_REMOVED" : "RESTRICTED");
        mapper.restrictSources(tenant.value(), turn.value(), deleted ? "DELETED" : "RESTRICTED");
    }

    @Override
    public void redact(ResourceId tenant, ResourceId turn, boolean includeUser) {
        mapper.redactMessages(tenant.value(), turn.value(), includeUser);
        mapper.redactCitations(tenant.value(), turn.value());
        mapper.redactFeedback(tenant.value(), turn.value());
    }

    @Override
    public void blockChat(ResourceId tenant, ResourceId session) {
        mapper.block(tenant.value(), session.value());
    }

    @Override
    public void tombstoneChat(ResourceId tenant, ResourceId session) {
        mapper.tombstone(tenant.value(), session.value());
    }

    @Override
    public boolean absent(ResourceId tenant, String kind, ResourceId resource) {
        ResourceId after = null;
        while (true) {
            var batch = affected(tenant, kind, resource, after, 100);
            for (var turn : batch)
                if (mapper.remaining(tenant.value(), turn.id().value(), "CHAT".equals(kind)) != 0)
                    return false;
            if (batch.size() < 100) break;
            after = batch.getLast().id();
        }
        return !"CHAT".equals(kind)
                || mapper.remainingSession(tenant.value(), resource.value()) == 0;
    }
}
