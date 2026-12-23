package com.zhuxing.cskb.governance.api;

import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.id.ResourceId;
import java.time.Instant;

/** Reserve joins the caller transaction. Dispatch must return after its transaction commits. */
public interface ModelCallService {
    record Reserve(
            String callId,
            ResourceId turnId,
            ResourceId jobId,
            String purpose,
            ResourceId modelProfileId,
            int profileRevision,
            String modelSignature,
            long estimatedInputTokens,
            int maxOutputTokens) {}

    record Reservation(
            String callId, String reservationState, int maxOutputTokens, Instant expiresAt) {}

    record Dispatch(int profileRevision, String modelSignature) {}

    record DispatchResult(String callId, boolean dispatchAllowed, String reservationState) {}

    record Settle(
            String usageHash,
            String providerRequestId,
            String usageStatus,
            Long inputTokens,
            Long outputTokens,
            int profileRevision,
            String modelSignature) {}

    record SettleResult(String callId, String reservationState, String cost, String currency) {}

    record State(
            String callId,
            String reservationState,
            boolean dispatchAllowed,
            String providerRequestId,
            String usageStatus,
            Long inputTokens,
            Long outputTokens,
            String cost,
            String currency,
            boolean reconciliationRequired) {}

    /**
     * Binds verified service claims to the stored owner, including completed/expired work. Live
     * owner eligibility is checked by reserve and the first dispatch only.
     */
    void requireOwner(TenantContext context, String callId, ResourceId turnId, ResourceId jobId);

    Reservation reserve(TenantContext context, Reserve request);

    DispatchResult dispatch(TenantContext context, String callId, Dispatch request);

    State status(TenantContext context, String callId);

    SettleResult settle(TenantContext context, String callId, Settle request);

    SettleResult reconcile(TenantContext context, String callId, Settle request);

    boolean releaseUndispatched(TenantContext context, String callId);

    int recoverExpired(TenantContext context, int limit);
}
