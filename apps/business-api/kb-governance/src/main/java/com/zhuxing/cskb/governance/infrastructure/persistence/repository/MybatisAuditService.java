package com.zhuxing.cskb.governance.infrastructure.persistence.repository;

import com.zhuxing.cskb.governance.api.*;
import com.zhuxing.cskb.governance.infrastructure.persistence.entity.AuditEventEntity;
import com.zhuxing.cskb.governance.infrastructure.persistence.mapper.AuditEventMapper;

public final class MybatisAuditService implements AuditService {
    private final AuditEventMapper mapper;

    public MybatisAuditService(AuditEventMapper mapper) {
        this.mapper = mapper;
    }

    public void append(AuditEvent event) {
        if (event.context().tenant() == null)
            throw new IllegalArgumentException("AUDIT_TENANT_REQUIRED");
        var row = new AuditEventEntity();
        row.setId(event.id().value());
        row.setActorType(event.actor().name());
        row.setActorMemberId(
                event.actor() == AuditEvent.Actor.MEMBER
                        ? event.context().tenant().memberId().value()
                        : null);
        row.setAction(event.action());
        row.setResourceType(event.resourceType());
        row.setResourceId(event.resourceId() == null ? null : event.resourceId().value());
        row.setOutcome(event.outcome().name());
        row.setOccurredAt(event.occurredAt());
        row.setTraceId(event.context().request().traceId());
        if (mapper.append(row) != 1) throw new IllegalStateException("AUDIT_APPEND_FAILED");
    }
}
