package com.zhuxing.cskb.boot.bootstrap;

import com.zhuxing.cskb.common.id.IdGenerator;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.governance.api.AuditEvent;
import com.zhuxing.cskb.governance.api.AuditService;
import com.zhuxing.cskb.knowledge.application.gateway.KnowledgeAuditGateway;
import com.zhuxing.cskb.platform.infrastructure.context.ExecutionContexts;
import java.time.Clock;

public final class KnowledgeAuditAdapter implements KnowledgeAuditGateway {
    private final AuditService audits;
    private final IdGenerator ids;
    private final Clock clock;

    public KnowledgeAuditAdapter(AuditService audits, IdGenerator ids, Clock clock) {
        this.audits = audits;
        this.ids = ids;
        this.clock = clock;
    }

    @Override
    public void knowledgeBaseCreated(
            ResourceId tenantId, ResourceId actorMemberId, ResourceId kbId) {
        append(tenantId, actorMemberId, kbId, "KB_CREATED");
    }

    @Override
    public void knowledgeBaseUpdated(
            ResourceId tenantId, ResourceId actorMemberId, ResourceId kbId) {
        append(tenantId, actorMemberId, kbId, "KB_UPDATED");
    }

    @Override
    public void memberRoleChanged(ResourceId tenantId, ResourceId actorMemberId, ResourceId kbId) {
        append(tenantId, actorMemberId, kbId, "KB_MEMBER_ROLE_CHANGED");
    }

    @Override
    public void memberRevoked(ResourceId tenantId, ResourceId actorMemberId, ResourceId kbId) {
        append(tenantId, actorMemberId, kbId, "KB_MEMBER_REVOKED");
    }

    private void append(
            ResourceId tenantId, ResourceId actorMemberId, ResourceId kbId, String action) {
        var context = ExecutionContexts.current();
        if (context == null
                || context.tenant() == null
                || !context.tenant().tenantId().equals(tenantId)
                || !actorMemberId.equals(context.tenant().memberId())) {
            throw new IllegalStateException("AUDIT_REQUEST_CONTEXT_REQUIRED");
        }
        audits.append(
                new AuditEvent(
                        ids.next(),
                        context,
                        AuditEvent.Actor.MEMBER,
                        action,
                        "KNOWLEDGE_BASE",
                        kbId,
                        AuditEvent.Outcome.SUCCESS,
                        clock.instant()));
    }
}
