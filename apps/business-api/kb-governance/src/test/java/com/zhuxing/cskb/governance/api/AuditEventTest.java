package com.zhuxing.cskb.governance.api;

import static org.junit.jupiter.api.Assertions.*;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.context.RequestContext;
import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.id.ResourceId;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class AuditEventTest {
    @Test
    void explicitAuditServiceAcceptsOnlyStructuredEvents() {
        var request =
                new RequestContext(
                        "test", "1".repeat(32), "2".repeat(16), RequestContext.Origin.JOB);
        var context =
                new ExecutionContext(request, new TenantContext(new ResourceId("1000"), null));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new AuditEvent(
                                new ResourceId("1"),
                                context,
                                AuditEvent.Actor.MEMBER,
                                "LOGIN",
                                "USER",
                                null,
                                AuditEvent.Outcome.SUCCESS,
                                Instant.EPOCH));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new AuditEvent(
                                new ResourceId("1"),
                                context,
                                AuditEvent.Actor.SYSTEM,
                                "SELECT password FROM users",
                                "USER",
                                null,
                                AuditEvent.Outcome.SUCCESS,
                                Instant.EPOCH));
        var event =
                new AuditEvent(
                        new ResourceId("1"),
                        context,
                        AuditEvent.Actor.SYSTEM,
                        "BOOTSTRAP_COMPLETED",
                        "TENANT",
                        new ResourceId("1000"),
                        AuditEvent.Outcome.SUCCESS,
                        Instant.EPOCH);
        var stored = new java.util.ArrayList<AuditEvent>();
        AuditService service = stored::add;
        service.append(event);
        assertEquals(event, stored.getFirst());
    }
}
