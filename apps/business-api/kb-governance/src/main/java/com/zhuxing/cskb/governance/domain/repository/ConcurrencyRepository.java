package com.zhuxing.cskb.governance.domain.repository;

import com.zhuxing.cskb.governance.domain.model.LeaseSlot;
import java.time.Instant;
import java.util.List;

/** Global methods are narrow SQL exceptions and must validate the bound authenticated tenant. */
public interface ConcurrencyRepository {
    void lockEnvironment(String environment);

    int activeCount(String scopeKey, Instant now);

    boolean claim(LeaseSlot slot, Instant now);

    List<LeaseSlot> slots(String tenantId, String token, boolean lock);

    int renew(String tenantId, String token, Instant now, Instant expiresAt);

    int release(String tenantId, String token);
}
