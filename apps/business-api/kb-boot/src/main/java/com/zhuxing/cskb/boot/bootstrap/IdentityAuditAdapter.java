package com.zhuxing.cskb.boot.bootstrap;

import com.zhuxing.cskb.common.id.*;
import com.zhuxing.cskb.governance.api.*;
import com.zhuxing.cskb.identity.application.gateway.IdentityAuditGateway;
import com.zhuxing.cskb.platform.infrastructure.context.ExecutionContexts;
import java.time.Clock;

public final class IdentityAuditAdapter implements IdentityAuditGateway {
    private final AuditService audits;
    private final IdGenerator ids;
    private final Clock clock;

    public IdentityAuditAdapter(AuditService audits, IdGenerator ids, Clock clock) {
        this.audits = audits;
        this.ids = ids;
        this.clock = clock;
    }

    public void memberChanged(
            ResourceId tenant, ResourceId actor, ResourceId member, String action) {
        var context = ExecutionContexts.current();
        if (context == null
                || context.tenant() == null
                || !context.tenant().tenantId().equals(tenant)
                || !actor.equals(context.tenant().memberId()))
            throw new IllegalStateException("AUDIT_REQUEST_CONTEXT_REQUIRED");
        audits.append(
                new AuditEvent(
                        ids.next(),
                        context,
                        AuditEvent.Actor.MEMBER,
                        action,
                        "TENANT_MEMBER",
                        member,
                        AuditEvent.Outcome.SUCCESS,
                        clock.instant()));
    }

    public void invitationAccepted(ResourceId tenant, ResourceId member) {
        var context = ExecutionContexts.current();
        if (context == null
                || context.tenant() == null
                || !context.tenant().tenantId().equals(tenant))
            throw new IllegalStateException("AUDIT_REQUEST_CONTEXT_REQUIRED");
        audits.append(
                new AuditEvent(
                        ids.next(),
                        context,
                        AuditEvent.Actor.SERVICE,
                        "INVITATION_ACCEPTED",
                        "TENANT_MEMBER",
                        member,
                        AuditEvent.Outcome.SUCCESS,
                        clock.instant()));
    }
}
