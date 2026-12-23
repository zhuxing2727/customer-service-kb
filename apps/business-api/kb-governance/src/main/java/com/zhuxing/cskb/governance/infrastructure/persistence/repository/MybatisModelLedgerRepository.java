package com.zhuxing.cskb.governance.infrastructure.persistence.repository;

import com.zhuxing.cskb.common.error.*;
import com.zhuxing.cskb.governance.domain.model.*;
import com.zhuxing.cskb.governance.domain.repository.ModelLedgerRepository;
import com.zhuxing.cskb.governance.infrastructure.persistence.converter.GovernanceEntityConverter;
import com.zhuxing.cskb.governance.infrastructure.persistence.mapper.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

public final class MybatisModelLedgerRepository implements ModelLedgerRepository {
    private final GovernanceCallMapper calls;
    private final GovernanceQuotaMapper quotas;
    private final GovernanceUsageMapper usage;
    private final GovernanceEntityConverter converter = new GovernanceEntityConverter();

    public MybatisModelLedgerRepository(
            GovernanceCallMapper calls, GovernanceQuotaMapper quotas, GovernanceUsageMapper usage) {
        this.calls = calls;
        this.quotas = quotas;
        this.usage = usage;
    }

    public CallReservation findCall(String callId, boolean lock) {
        return converter.domain(calls.find(callId, lock));
    }

    public List<QuotaAccount> lockCurrentQuotas(String tenantId, String memberId, Instant now) {
        var result = new ArrayList<QuotaAccount>();
        var tenant = quotas.lockCurrent("TENANT", tenantId, now);
        if (tenant.size() != 1) {
            throw new BusinessException(ErrorCode.QUOTA_EXCEEDED);
        }
        result.add(converter.domain(tenant.getFirst()));
        if (memberId != null) {
            var member = quotas.lockCurrent("MEMBER", memberId, now);
            if (member.size() != 1) {
                throw new BusinessException(ErrorCode.QUOTA_EXCEEDED);
            }
            result.add(converter.domain(member.getFirst()));
        }
        return result;
    }

    public QuotaAccount quota(String id, boolean lock) {
        return converter.domain(quotas.find(id, lock));
    }

    public List<QuotaAccount> quotas(Instant from, Instant to) {
        return quotas.list(from, to).stream().map(converter::domain).toList();
    }

    public void reserveQuota(String id, long tokens, BigDecimal cost) {
        changed(quotas.reserve(id, tokens, cost));
    }

    public void releaseQuota(String id, long tokens, BigDecimal cost) {
        changed(quotas.release(id, tokens, cost));
    }

    public void settleQuota(
            String id,
            long reservedTokens,
            BigDecimal reservedCost,
            long actualTokens,
            BigDecimal actualCost) {
        changed(quotas.settle(id, reservedTokens, reservedCost, actualTokens, actualCost));
    }

    public boolean updateQuota(
            QuotaAccount q, long requests, long tokens, BigDecimal cost, int concurrency) {
        return quotas.updateLimits(q.id(), q.rowVersion(), requests, tokens, cost, concurrency)
                == 1;
    }

    public void insertCall(CallReservation call) {
        changed(calls.insertCall(converter.entity(call)));
    }

    public boolean dispatch(CallReservation call, Instant now) {
        return calls.dispatch(call.id(), call.rowVersion(), now) == 1;
    }

    public void markUnknown(CallReservation call, String providerId, Instant next) {
        changed(calls.unknown(call.id(), call.rowVersion(), providerId, next));
    }

    public void flagConflict(CallReservation call, UsageDispute dispute, Instant next) {
        var allocation =
                new QuotaAllocation(
                        1,
                        call.allocations().tenantQuotaId(),
                        call.allocations().memberQuotaId(),
                        dispute);
        changed(calls.flagConflict(call.id(), converter.write(allocation), next));
    }

    public void complete(
            CallReservation call,
            String state,
            String hash,
            BigDecimal cost,
            String providerId,
            Instant now) {
        changed(calls.complete(call.id(), call.rowVersion(), state, hash, cost, providerId, now));
    }

    public void releaseCall(CallReservation call, Instant now) {
        changed(calls.release(call.id(), call.rowVersion(), now));
    }

    public UsageRecord usage(String callId) {
        return converter.domain(usage.find(callId));
    }

    public void saveUsage(UsageRecord record) {
        var row = converter.entity(record);
        changed(
                usage.find(record.callId()) == null
                        ? usage.insertUsage(row)
                        : usage.updateUsage(row));
    }

    public List<String> recoveryCandidates(Instant now, int limit) {
        return calls.recovery(now, limit);
    }

    private static void changed(int rows) {
        if (rows != 1) {
            throw new BusinessException(ErrorCode.VERSION_CONFLICT);
        }
    }
}
