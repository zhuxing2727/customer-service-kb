package com.zhuxing.cskb.conversation.application.service;

import com.zhuxing.cskb.common.context.*;
import com.zhuxing.cskb.common.error.*;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.conversation.api.ConversationRetention;
import com.zhuxing.cskb.conversation.domain.repository.ConversationRetentionRepository;
import org.springframework.transaction.support.TransactionOperations;

public final class ConversationRetentionApplicationService implements ConversationRetention {
    private final ConversationRetentionRepository repository;
    private final ConversationApplicationService conversations;
    private final TransactionOperations transactions;

    public ConversationRetentionApplicationService(
            ConversationRetentionRepository repository,
            ConversationApplicationService conversations,
            TransactionOperations transactions) {
        this.repository = repository;
        this.conversations = conversations;
        this.transactions = transactions;
    }

    private static ResourceId tenant(ExecutionContext c) {
        if (c == null || c.tenant() == null) throw new BusinessException(ErrorCode.AUTH_REQUIRED);
        return c.tenant().tenantId();
    }

    private void apply(
            ExecutionContext context, String kind, ResourceId resource, boolean deleted) {
        ResourceId after = null;
        while (true) {
            var batch = repository.affected(tenant(context), kind, resource, after, 100);
            for (var turn : batch) {
                var owner =
                        context.withTenant(new TenantContext(tenant(context), turn.requestedBy()));
                transactions.executeWithoutResult(
                        status -> {
                            // Owner is read from the persisted turn, never accepted from an HTTP
                            // caller.
                            repository.restrict(tenant(context), turn.id(), deleted);
                            repository.redact(tenant(context), turn.id(), "CHAT".equals(kind));
                        });
                conversations.cancelForRetention(owner, turn.id());
            }
            if (batch.size() < 100) break;
            after = batch.getLast().id();
        }
    }

    @Override
    public void restrictDocument(ExecutionContext c, ResourceId id) {
        apply(c, "DOCUMENT", id, false);
    }

    @Override
    public void restrictKnowledgeBase(ExecutionContext c, ResourceId id) {
        apply(c, "KB", id, false);
    }

    @Override
    public void deleteDocumentContent(ExecutionContext c, ResourceId id) {
        apply(c, "DOCUMENT", id, true);
    }

    @Override
    public void deleteKnowledgeBaseContent(ExecutionContext c, ResourceId id) {
        apply(c, "KB", id, true);
    }

    @Override
    public void blockChat(ExecutionContext c, ResourceId id) {
        transactions.executeWithoutResult(status -> repository.blockChat(tenant(c), id));
        apply(c, "CHAT", id, false);
    }

    @Override
    public void deleteChatContent(ExecutionContext c, ResourceId id) {
        blockChat(c, id);
        apply(c, "CHAT", id, true);
        transactions.executeWithoutResult(status -> repository.tombstoneChat(tenant(c), id));
    }

    @Override
    public boolean documentContentAbsent(ExecutionContext c, ResourceId id) {
        return repository.absent(tenant(c), "DOCUMENT", id);
    }

    @Override
    public boolean knowledgeBaseContentAbsent(ExecutionContext c, ResourceId id) {
        return repository.absent(tenant(c), "KB", id);
    }

    @Override
    public boolean chatContentAbsent(ExecutionContext c, ResourceId id) {
        return repository.absent(tenant(c), "CHAT", id);
    }
}
