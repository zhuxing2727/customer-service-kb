package com.zhuxing.cskb.governance.domain.repository;

import com.zhuxing.cskb.governance.domain.model.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public interface ModelLedgerRepository {
    CallReservation findCall(String callId, boolean lock);

    List<QuotaAccount> lockCurrentQuotas(String tenantId, String memberId, Instant now);

    QuotaAccount quota(String id, boolean lock);

    List<QuotaAccount> quotas(Instant from, Instant to);

    void reserveQuota(String id, long tokens, BigDecimal cost);

    void releaseQuota(String id, long tokens, BigDecimal cost);

    void settleQuota(
            String id,
            long reservedTokens,
            BigDecimal reservedCost,
            long actualTokens,
            BigDecimal actualCost);

    boolean updateQuota(
            QuotaAccount quota, long requests, long tokens, BigDecimal cost, int concurrency);

    void insertCall(CallReservation call);

    boolean dispatch(CallReservation call, Instant now);

    void markUnknown(CallReservation call, String providerId, Instant next);

    void flagConflict(CallReservation call, UsageDispute dispute, Instant next);

    void complete(
            CallReservation call,
            String state,
            String usageHash,
            BigDecimal cost,
            String providerId,
            Instant now);

    void releaseCall(CallReservation call, Instant now);

    UsageRecord usage(String callId);

    void saveUsage(UsageRecord usage);

    List<String> recoveryCandidates(Instant now, int limit);
}
