package com.zhuxing.cskb.governance.infrastructure.persistence.converter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.governance.domain.model.*;
import com.zhuxing.cskb.governance.infrastructure.persistence.entity.*;

public final class GovernanceEntityConverter {
    private final ObjectMapper json = new ObjectMapper();

    public String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (com.fasterxml.jackson.core.JsonProcessingException error) {
            throw new IllegalStateException("INVALID_LEDGER_SNAPSHOT");
        }
    }

    public <T> T read(String value, Class<T> type) {
        try {
            return json.readValue(value, type);
        } catch (com.fasterxml.jackson.core.JsonProcessingException error) {
            throw new IllegalStateException("INVALID_LEDGER_SNAPSHOT");
        }
    }

    public ControlledProfile domain(ModelProfileEntity e) {
        if (e == null) {
            return null;
        }
        return new ControlledProfile(
                e.id,
                e.name,
                e.modelType,
                e.providerCode,
                e.modelName,
                e.profileRevision,
                e.maxInputTokens,
                e.maxOutputTokens,
                e.embeddingDimension,
                e.configSignature,
                e.status);
    }

    public TenantModelPolicy domain(TenantModelPolicyEntity e) {
        if (e == null) {
            return null;
        }
        return new TenantModelPolicy(
                e.id,
                e.defaultChatProfileId,
                e.defaultRerankProfileId,
                e.activeEmbeddingProfileId,
                e.modelPolicyRevision);
    }

    public QuotaAccount domain(QuotaPolicyEntity e) {
        if (e == null) {
            return null;
        }
        return new QuotaAccount(
                e.id,
                e.scopeType,
                e.scopeId,
                e.periodStart,
                e.periodEnd,
                e.requestLimit,
                e.tokenLimit,
                e.costLimit,
                e.reservedCost,
                e.spentCost,
                e.reservedTokens,
                e.spentTokens,
                e.reservedRequests,
                e.spentRequests,
                e.concurrencyLimit,
                e.currency,
                e.enabled,
                e.rowVersion);
    }

    public CallReservation domain(ModelCallReservationEntity e) {
        if (e == null) {
            return null;
        }
        return new CallReservation(
                e.id,
                e.callId,
                e.memberId,
                e.turnId,
                e.jobId,
                e.modelProfileId,
                e.profileRevision,
                e.purpose,
                e.state,
                read(e.quotaAllocationsJson, QuotaAllocation.class),
                e.reservedTokens,
                e.reservedCost,
                e.actualCost,
                e.currency,
                e.maxOutputTokens,
                e.providerRequestId,
                e.dispatchStartedAt,
                e.settledAt,
                e.nextReconcileAt,
                e.reservationExpiresAt,
                e.usageHash,
                read(e.priceSnapshotJson, PriceSnapshot.class),
                e.requestUnits,
                e.rowVersion);
    }

    public ModelCallReservationEntity entity(CallReservation d) {
        var e = new ModelCallReservationEntity();
        e.id = d.id();
        e.callId = d.callId();
        e.memberId = d.memberId();
        e.turnId = d.turnId();
        e.jobId = d.jobId();
        e.modelProfileId = d.modelProfileId();
        e.profileRevision = d.profileRevision();
        e.purpose = d.purpose();
        e.state = d.state();
        e.quotaAllocationsJson = write(d.allocations());
        e.reservedTokens = d.reservedTokens();
        e.reservedCost = d.reservedCost();
        e.actualCost = d.actualCost();
        e.currency = d.currency();
        e.maxOutputTokens = d.maxOutputTokens();
        e.providerRequestId = d.providerRequestId();
        e.dispatchStartedAt = d.dispatchStartedAt();
        e.settledAt = d.settledAt();
        e.nextReconcileAt = d.nextReconcileAt();
        e.reservationExpiresAt = d.reservationExpiresAt();
        e.usageHash = d.usageHash();
        e.priceSnapshotJson = write(d.price());
        e.requestUnits = d.requestUnits();
        e.rowVersion = d.rowVersion();
        return e;
    }

    public UsageRecord domain(ModelUsageEntity e) {
        if (e == null) {
            return null;
        }
        return new UsageRecord(
                e.id,
                e.callId,
                e.memberId,
                e.turnId,
                e.jobId,
                e.modelProfileId,
                e.purpose,
                e.inputTokens,
                e.outputTokens,
                e.estimatedTokens,
                e.chargeStatus,
                e.cost,
                e.currency,
                e.latencyMs,
                e.providerRequestId,
                e.status,
                read(e.priceSnapshotJson, PriceSnapshot.class),
                e.traceId);
    }

    public ModelUsageEntity entity(UsageRecord d) {
        var e = new ModelUsageEntity();
        e.id = d.id();
        e.callId = d.callId();
        e.memberId = d.memberId();
        e.turnId = d.turnId();
        e.jobId = d.jobId();
        e.modelProfileId = d.modelProfileId();
        e.purpose = d.purpose();
        e.inputTokens = d.inputTokens();
        e.outputTokens = d.outputTokens();
        e.estimatedTokens = d.estimatedTokens();
        e.chargeStatus = d.chargeStatus();
        e.cost = d.cost();
        e.currency = d.currency();
        e.latencyMs = d.latencyMs();
        e.providerRequestId = d.providerRequestId();
        e.status = d.status();
        e.priceSnapshotJson = write(d.price());
        e.traceId = d.traceId();
        return e;
    }

    public LeaseSlot domain(ConcurrencyLeaseEntity e) {
        if (e == null) {
            return null;
        }
        return new LeaseSlot(
                e.id,
                e.tenantId,
                e.turnId,
                e.jobId,
                e.scopeKey,
                e.slotNo,
                e.ownerInstance,
                e.leaseToken,
                e.expiresAt,
                e.heartbeatAt);
    }

    public ConcurrencyLeaseEntity entity(LeaseSlot d) {
        var e = new ConcurrencyLeaseEntity();
        e.id = d.id();
        e.tenantId = d.tenantId();
        e.turnId = d.turnId();
        e.jobId = d.jobId();
        e.scopeKey = d.scopeKey();
        e.slotNo = d.slotNo();
        e.ownerInstance = d.ownerInstance();
        e.leaseToken = d.leaseToken();
        e.expiresAt = d.expiresAt();
        e.heartbeatAt = d.heartbeatAt();
        return e;
    }
}
