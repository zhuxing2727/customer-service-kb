package com.zhuxing.cskb.governance.infrastructure.persistence.repository;

import com.zhuxing.cskb.governance.domain.model.LeaseSlot;
import com.zhuxing.cskb.governance.domain.repository.ConcurrencyRepository;
import com.zhuxing.cskb.governance.infrastructure.persistence.converter.GovernanceEntityConverter;
import com.zhuxing.cskb.governance.infrastructure.persistence.mapper.GovernanceConcurrencyMapper;
import com.zhuxing.cskb.platform.infrastructure.context.ExecutionContexts;
import java.time.Instant;
import java.util.List;

public final class MybatisConcurrencyRepository implements ConcurrencyRepository {
    private final GovernanceConcurrencyMapper mapper;
    private final GovernanceEntityConverter converter = new GovernanceEntityConverter();

    public MybatisConcurrencyRepository(GovernanceConcurrencyMapper mapper) {
        this.mapper = mapper;
    }

    public void lockEnvironment(String environment) {
        mapper.lockEnvironment(tenant(), environment);
    }

    public int activeCount(String scopeKey, Instant now) {
        return scopeKey.startsWith("environment:")
                ? mapper.activeCount(tenant(), scopeKey, now)
                : mapper.activeScopedCount(scopeKey, now);
    }

    public boolean claim(LeaseSlot slot, Instant now) {
        requireTenant(slot.tenantId());
        if (slot.scopeKey().startsWith("environment:")) {
            mapper.deleteExpired(tenant(), slot.scopeKey(), slot.slotNo(), now);
        } else {
            mapper.deleteScopedExpired(slot.scopeKey(), slot.slotNo(), now);
        }
        return mapper.insertSlot(tenant(), converter.entity(slot)) == 1;
    }

    public List<LeaseSlot> slots(String tenantId, String token, boolean lock) {
        requireTenant(tenantId);
        return mapper.slots(token, lock).stream().map(converter::domain).toList();
    }

    public int renew(String tenantId, String token, Instant now, Instant expiry) {
        requireTenant(tenantId);
        return mapper.renew(token, now, expiry);
    }

    public int release(String tenantId, String token) {
        requireTenant(tenantId);
        return mapper.release(token);
    }

    private static String tenant() {
        return ExecutionContexts.requireTenant().tenantId().value();
    }

    private static void requireTenant(String tenantId) {
        if (!tenant().equals(tenantId)) {
            throw new IllegalStateException("CONCURRENCY_TENANT_MISMATCH");
        }
    }
}
