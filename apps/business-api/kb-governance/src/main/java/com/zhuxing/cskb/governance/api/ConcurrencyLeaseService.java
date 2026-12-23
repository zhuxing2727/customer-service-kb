package com.zhuxing.cskb.governance.api;

import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.id.ResourceId;
import java.time.Instant;
import java.util.List;

/** Persisted ENV -> TENANT -> MEMBER slots; callers verify before send, output and completion. */
public interface ConcurrencyLeaseService {
    record Acquire(ResourceId turnId, ResourceId jobId, String ownerInstance) {}

    record Slot(String scopeKey, int slotNo) {}

    record Lease(String token, Instant expiresAt, List<Slot> slots) {
        public Lease {
            slots = List.copyOf(slots);
        }
    }

    Lease acquire(TenantContext context, Acquire request);

    Lease renew(TenantContext context, String token);

    boolean valid(TenantContext context, String token);

    void requireValid(TenantContext context, String token);

    boolean release(TenantContext context, String token);
}
