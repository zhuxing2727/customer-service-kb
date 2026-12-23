package com.zhuxing.cskb.governance.api;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.id.ResourceId;
import java.time.Instant;
import java.util.Objects;

/** No free-form body, SQL, credentials, prompt or before/after JSON enters this minimal port. */
public record AuditEvent(
        ResourceId id,
        ExecutionContext context,
        Actor actor,
        String action,
        String resourceType,
        ResourceId resourceId,
        Outcome outcome,
        Instant occurredAt) {
    public enum Actor {
        MEMBER,
        SYSTEM,
        SERVICE
    }

    public enum Outcome {
        SUCCESS,
        DENIED,
        FAILED
    }

    public AuditEvent {
        Objects.requireNonNull(id);
        Objects.requireNonNull(context);
        Objects.requireNonNull(actor);
        Objects.requireNonNull(outcome);
        Objects.requireNonNull(occurredAt);
        if (context.tenant() == null
                || (actor == Actor.MEMBER && context.tenant().memberId() == null)
                || action == null
                || !action.matches("[A-Z][A-Z0-9_.:]{0,127}")
                || resourceType == null
                || !resourceType.matches("[A-Z][A-Z0-9_]{0,63}"))
            throw new IllegalArgumentException("INVALID_AUDIT_RECORD");
    }
}
