package com.zhuxing.cskb.governance.application.service;

import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.*;
import com.zhuxing.cskb.governance.api.*;
import com.zhuxing.cskb.governance.application.gateway.*;
import com.zhuxing.cskb.governance.domain.model.*;
import com.zhuxing.cskb.governance.domain.policy.*;
import com.zhuxing.cskb.governance.domain.repository.ModelLedgerRepository;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.springframework.transaction.annotation.*;

public class ModelCallApplicationService implements ModelCallService {
    private final ModelLedgerRepository repository;
    private final ModelGovernance models;
    private final ApprovedModelCatalog catalog;
    private final GovernanceAccess access;
    private final ModelCostPolicy costs;
    private final IdGenerator ids;
    private final Clock clock;
    private final ModelCallOwnership ownership;

    public ModelCallApplicationService(
            ModelLedgerRepository repository,
            ModelGovernance models,
            ApprovedModelCatalog catalog,
            GovernanceAccess access,
            ModelCostPolicy costs,
            IdGenerator ids,
            Clock clock,
            ModelCallOwnership ownership) {
        this.repository = repository;
        this.models = models;
        this.catalog = catalog;
        this.access = access;
        this.costs = costs;
        this.ids = ids;
        this.clock = clock;
        this.ownership = ownership;
    }

    @Override
    @Transactional
    public Reservation reserve(TenantContext context, Reserve request) {
        access.requireTenant(context);
        GovernanceRules.require(
                request != null && request.modelProfileId() != null, ErrorCode.VALIDATION_ERROR);
        callId(request.callId());
        GovernanceRules.owner(id(request.turnId()), id(request.jobId()));
        var billedMember = ownership.requireOwner(context, request.turnId(), request.jobId());
        GovernanceRules.require(
                context.memberId() == null || context.memberId().equals(billedMember),
                ErrorCode.RESOURCE_UNAVAILABLE);
        context = new TenantContext(context.tenantId(), billedMember, context.permissions());
        GovernanceRules.purpose(request.purpose());
        GovernanceRules.require(
                request.estimatedInputTokens() >= 0
                        && request.maxOutputTokens() >= 0
                        && request.maxOutputTokens() <= 32768,
                ErrorCode.VALIDATION_ERROR);
        var profile =
                requireCallProfile(
                        context,
                        request.turnId(),
                        request.jobId(),
                        request.modelProfileId(),
                        request.profileRevision(),
                        request.modelSignature(),
                        request.purpose(),
                        request.estimatedInputTokens(),
                        request.maxOutputTokens());
        GovernanceRules.require(
                request.estimatedInputTokens() <= profile.maxInputTokens()
                        && (profile.maxOutputTokens() == null
                                ? request.maxOutputTokens() == 0
                                : request.maxOutputTokens() <= profile.maxOutputTokens()),
                ErrorCode.VALIDATION_ERROR);
        Instant now = clock.instant();
        var existing = repository.findCall(request.callId(), true);
        if (existing != null) {
            GovernanceRules.require(
                    same(existing, context, request), ErrorCode.IDEMPOTENCY_CONFLICT);
            return view(existing);
        }
        var quotas =
                repository.lockCurrentQuotas(
                        context.tenantId().value(), id(context.memberId()), now);
        var approval =
                catalog.requireApproved(
                        context.tenantId(), request.modelProfileId(), request.profileRevision());
        GovernanceRules.require(
                approval.currency() != null
                        && approval.currency().matches("[A-Z]{3}")
                        && approval.inputPerMillion() != null
                        && approval.outputPerMillion() != null,
                ErrorCode.FEATURE_DISABLED);
        var price =
                new PriceSnapshot(
                        1,
                        request.modelSignature(),
                        approval.pricingRevision(),
                        approval.currency(),
                        approval.inputPerMillion(),
                        approval.outputPerMillion(),
                        request.estimatedInputTokens());
        long tokens =
                GovernanceRules.tokens(request.estimatedInputTokens(), request.maxOutputTokens());
        BigDecimal cost =
                costs.reserveMaximum(
                        request.estimatedInputTokens(), request.maxOutputTokens(), price);
        GovernanceRules.require(
                quotas.size() == (context.memberId() == null ? 1 : 2)
                        && "TENANT".equals(quotas.getFirst().scopeType()),
                ErrorCode.QUOTA_EXCEEDED);
        for (var quota : quotas) {
            GovernanceRules.capacity(quota, tokens, cost, approval.currency());
            repository.reserveQuota(quota.id(), tokens, cost);
        }
        var allocation =
                new QuotaAllocation(
                        1, quotas.getFirst().id(), quotas.size() == 2 ? quotas.get(1).id() : null);
        var call =
                new CallReservation(
                        ids.next().value(),
                        request.callId(),
                        id(context.memberId()),
                        id(request.turnId()),
                        id(request.jobId()),
                        request.modelProfileId().value(),
                        request.profileRevision(),
                        request.purpose(),
                        "RESERVED",
                        allocation,
                        tokens,
                        cost,
                        null,
                        approval.currency(),
                        request.maxOutputTokens(),
                        null,
                        null,
                        null,
                        null,
                        now.plusSeconds(120),
                        null,
                        price,
                        1,
                        0);
        repository.insertCall(call);
        return view(call);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public DispatchResult dispatch(TenantContext context, String callId, Dispatch request) {
        access.requireTenant(context);
        var call = required(callId, false);
        GovernanceRules.require(request != null, ErrorCode.VALIDATION_ERROR);
        signature(call, request.profileRevision(), request.modelSignature());
        if (!"RESERVED".equals(call.state())) {
            return new DispatchResult(callId, false, call.state());
        }
        // Admission uses the live owner; historical accounting uses the saved billed member.
        var billedMember =
                ownership.requireOwner(context, resource(call.turnId()), resource(call.jobId()));
        GovernanceRules.require(
                Objects.equals(call.memberId(), id(billedMember))
                        && (context.memberId() == null
                                || Objects.equals(call.memberId(), id(context.memberId()))),
                ErrorCode.RESOURCE_UNAVAILABLE);
        // Preserve owner -> reservation -> quota lock order, as in reserve.
        call = required(callId, true);
        if (!"RESERVED".equals(call.state())) {
            return new DispatchResult(callId, false, call.state());
        }
        // Recheck current approval before a first external side effect.
        requireCallProfile(
                context,
                resource(call.turnId()),
                resource(call.jobId()),
                new ResourceId(call.modelProfileId()),
                call.profileRevision(),
                request.modelSignature(),
                call.purpose(),
                call.price().estimatedInputTokens(),
                call.maxOutputTokens());
        if (!call.reservationExpiresAt().isAfter(clock.instant())) {
            releaseLocked(call);
            return new DispatchResult(callId, false, "EXPIRED_RELEASED");
        }
        boolean granted = repository.dispatch(call, clock.instant());
        GovernanceRules.require(granted, ErrorCode.VERSION_CONFLICT);
        return new DispatchResult(callId, true, "IN_FLIGHT");
    }

    @Override
    public void requireOwner(
            TenantContext context, String callId, ResourceId turnId, ResourceId jobId) {
        access.requireTenant(context);
        GovernanceRules.owner(id(turnId), id(jobId));
        var call = required(callId, false);
        GovernanceRules.require(
                Objects.equals(call.turnId(), id(turnId))
                        && Objects.equals(call.jobId(), id(jobId))
                        && (context.memberId() == null
                                || Objects.equals(call.memberId(), id(context.memberId()))),
                ErrorCode.RESOURCE_UNAVAILABLE);
        // Signed service claims bind the persisted owner even after its execution lease ends.
        // Requiring a live job here would strand UNKNOWN charges after completion or recovery.
    }

    @Override
    public State status(TenantContext context, String callId) {
        access.requireTenant(context);
        var call = required(callId, false);
        var usage = repository.usage(callId);
        return new State(
                call.callId(),
                call.state(),
                false,
                call.providerRequestId(),
                usage == null
                        ? null
                        : "RECONCILED".equals(usage.chargeStatus())
                                ? "ACTUAL"
                                : usage.chargeStatus(),
                usage == null ? null : usage.inputTokens(),
                usage == null ? null : usage.outputTokens(),
                money(call.actualCost()),
                call.currency(),
                "UNKNOWN".equals(call.state()) || call.nextReconcileAt() != null);
    }

    @Override
    @Transactional
    public SettleResult settle(TenantContext context, String callId, Settle request) {
        return settleInternal(context, callId, request, false);
    }

    @Override
    @Transactional
    public SettleResult reconcile(TenantContext context, String callId, Settle request) {
        access.requirePermission(context, "quota:manage");
        return settleInternal(context, callId, request, true);
    }

    private SettleResult settleInternal(
            TenantContext context, String callId, Settle request, boolean reconcile) {
        access.requireTenant(context);
        GovernanceRules.require(
                request != null
                        && request.usageHash() != null
                        && request.usageHash().matches("[a-f0-9]{64}")
                        && (request.inputTokens() == null || request.inputTokens() >= 0)
                        && (request.outputTokens() == null || request.outputTokens() >= 0)
                        && request.usageStatus() != null
                        && Set.of("ACTUAL", "ESTIMATED", "UNKNOWN").contains(request.usageStatus())
                        && (request.providerRequestId() == null
                                || request.providerRequestId().length() <= 255),
                ErrorCode.VALIDATION_ERROR);
        var call = required(callId, true);
        signature(call, request.profileRevision(), request.modelSignature());
        if (Set.of("SETTLED", "RECONCILED").contains(call.state())) {
            // Different usage never mutates a final ledger; preserve it for controlled
            // reconciliation.
            var previous = repository.usage(callId);
            if (!request.usageHash().equals(call.usageHash())
                    || previous == null
                    || !Objects.equals(previous.inputTokens(), request.inputTokens())
                    || !Objects.equals(previous.outputTokens(), request.outputTokens())
                    || !Objects.equals(previous.providerRequestId(), request.providerRequestId())
                    || !(previous.chargeStatus().equals(request.usageStatus())
                            || "RECONCILED".equals(previous.chargeStatus())
                                    && "ACTUAL".equals(request.usageStatus()))) {
                repository.flagConflict(
                        call,
                        new UsageDispute(
                                request.usageHash(),
                                request.providerRequestId(),
                                request.usageStatus(),
                                request.inputTokens(),
                                request.outputTokens(),
                                clock.instant().toString()),
                        clock.instant());
            }
            return result(call);
        }
        GovernanceRules.require(
                Set.of("IN_FLIGHT", "UNKNOWN").contains(call.state()), ErrorCode.VERSION_CONFLICT);
        if ("UNKNOWN".equals(request.usageStatus())) {
            repository.markUnknown(
                    call, request.providerRequestId(), clock.instant().plusSeconds(300));
            repository.saveUsage(usage(call, request, null, "UNKNOWN"));
            return new SettleResult(callId, "UNKNOWN", null, call.currency());
        }
        GovernanceRules.require(
                request.inputTokens() != null
                        && request.outputTokens() != null
                        && request.inputTokens() >= 0
                        && request.outputTokens() >= 0,
                ErrorCode.VALIDATION_ERROR);
        BigDecimal cost =
                costs.calculate(request.inputTokens(), request.outputTokens(), call.price());
        long tokens = GovernanceRules.tokens(request.inputTokens(), request.outputTokens());
        var originalQuotas = lockOriginalQuotas(call);
        boolean fits = true;
        for (var q : originalQuotas) {
            GovernanceRules.require(
                    q.currency().equals(call.currency()), ErrorCode.VERSION_CONFLICT);
            long otherReservedTokens = q.reservedTokens() - call.reservedTokens();
            BigDecimal otherReservedCost = q.reservedCost().subtract(call.reservedCost());
            GovernanceRules.require(
                    otherReservedTokens >= 0
                            && otherReservedCost.signum() >= 0
                            && q.reservedRequests() >= 1,
                    ErrorCode.VERSION_CONFLICT);
            fits &=
                    tokens <= q.tokenLimit() - q.spentTokens() - otherReservedTokens
                            && cost.compareTo(
                                            q.costLimit()
                                                    .subtract(q.spentCost())
                                                    .subtract(otherReservedCost))
                                    <= 0;
        }
        if (!fits) {
            repository.markUnknown(
                    call, request.providerRequestId(), clock.instant().plusSeconds(300));
            repository.saveUsage(usage(call, request, null, "UNKNOWN"));
            return new SettleResult(callId, "UNKNOWN", null, call.currency());
        }
        for (var q : originalQuotas) {
            repository.settleQuota(
                    q.id(), call.reservedTokens(), call.reservedCost(), tokens, cost);
        }
        String finalState = reconcile ? "RECONCILED" : "SETTLED";
        repository.saveUsage(
                usage(call, request, cost, reconcile ? "RECONCILED" : request.usageStatus()));
        repository.complete(
                call,
                finalState,
                request.usageHash(),
                cost,
                request.providerRequestId(),
                clock.instant());
        return new SettleResult(callId, finalState, money(cost), call.currency());
    }

    @Override
    @Transactional
    public boolean releaseUndispatched(TenantContext context, String callId) {
        access.requireTenant(context);
        var call = required(callId, true);
        if (!"RESERVED".equals(call.state())) {
            return false;
        }
        releaseLocked(call);
        return true;
    }

    @Override
    @Transactional
    public int recoverExpired(TenantContext context, int limit) {
        access.requireTenant(context);
        GovernanceRules.require(limit > 0 && limit <= 100, ErrorCode.VALIDATION_ERROR);
        int changed = 0;
        for (String callId : repository.recoveryCandidates(clock.instant(), limit)) {
            var call = required(callId, true);
            if ("RESERVED".equals(call.state())
                    && !call.reservationExpiresAt().isAfter(clock.instant())) {
                releaseLocked(call);
                changed++;
            } else if ("IN_FLIGHT".equals(call.state())
                    && !call.reservationExpiresAt().isAfter(clock.instant())) {
                repository.markUnknown(
                        call, call.providerRequestId(), clock.instant().plusSeconds(300));
                var request =
                        new Settle(
                                "0".repeat(64),
                                call.providerRequestId(),
                                "UNKNOWN",
                                null,
                                null,
                                call.profileRevision(),
                                call.price().configSignature());
                repository.saveUsage(usage(call, request, null, "UNKNOWN"));
                changed++;
            }
        }
        return changed;
    }

    private ModelGovernance.Profile requireCallProfile(
            TenantContext context,
            ResourceId turnId,
            ResourceId jobId,
            ResourceId profileId,
            int revision,
            String signature,
            String purpose,
            long estimatedInputTokens,
            int maxOutputTokens) {
        if (!"DOCUMENT_EMBEDDING".equals(purpose)
                || jobId == null
                || turnId != null
                || !ownership.assignedEmbeddingProfile(
                        context, turnId, jobId, profileId, revision, signature)) {
            return models.requireProfile(context, profileId, revision, signature, purpose);
        }
        var profile = models.requireEmbeddingProfile(context, profileId);
        GovernanceRules.require(profile != null, ErrorCode.RESOURCE_UNAVAILABLE);
        GovernanceRules.require(
                profileId.equals(profile.profileId())
                        && revision > 0
                        && profile.profileRevision() == revision
                        && signature != null
                        && signature.equals(profile.configSignature()),
                ErrorCode.VERSION_CONFLICT);
        GovernanceRules.require(
                "EMBEDDING".equals(profile.modelType())
                        && profile.maxInputTokens() > 0
                        && profile.maxOutputTokens() == null
                        && profile.embeddingDimension() != null
                        && profile.embeddingDimension() > 0,
                ErrorCode.FEATURE_DISABLED);
        GovernanceRules.require(
                estimatedInputTokens >= 0
                        && estimatedInputTokens <= profile.maxInputTokens()
                        && maxOutputTokens == 0,
                ErrorCode.VALIDATION_ERROR);
        return profile;
    }

    private List<QuotaAccount> lockOriginalQuotas(CallReservation call) {
        var quotas = new ArrayList<QuotaAccount>();
        quotas.add(repository.quota(call.allocations().tenantQuotaId(), true));
        if (call.allocations().memberQuotaId() != null) {
            quotas.add(repository.quota(call.allocations().memberQuotaId(), true));
        }
        GovernanceRules.require(
                quotas.stream().allMatch(Objects::nonNull), ErrorCode.VERSION_CONFLICT);
        return quotas;
    }

    private void releaseLocked(CallReservation call) {
        GovernanceRules.require(
                "RESERVED".equals(call.state()) && call.dispatchStartedAt() == null,
                ErrorCode.VERSION_CONFLICT);
        for (var q : lockOriginalQuotas(call)) {
            repository.releaseQuota(q.id(), call.reservedTokens(), call.reservedCost());
        }
        repository.releaseCall(call, clock.instant());
    }

    private UsageRecord usage(
            CallReservation call, Settle request, BigDecimal cost, String status) {
        var existing = repository.usage(call.callId());
        return new UsageRecord(
                existing == null ? ids.next().value() : existing.id(),
                call.callId(),
                call.memberId(),
                call.turnId(),
                call.jobId(),
                call.modelProfileId(),
                call.purpose(),
                request.inputTokens(),
                request.outputTokens(),
                "ESTIMATED".equals(status) ? call.reservedTokens() : null,
                status,
                cost,
                call.currency(),
                call.dispatchStartedAt() == null
                        ? 0
                        : Math.max(
                                0,
                                Duration.between(call.dispatchStartedAt(), clock.instant())
                                        .toMillis()),
                request.providerRequestId(),
                "UNKNOWN".equals(status) ? "RECONCILIATION_REQUIRED" : "COMPLETED",
                call.price(),
                "governance");
    }

    private CallReservation required(String callId, boolean lock) {
        callId(callId);
        var call = repository.findCall(callId, lock);
        GovernanceRules.require(call != null, ErrorCode.RESOURCE_UNAVAILABLE);
        return call;
    }

    private static void signature(CallReservation call, int revision, String signature) {
        GovernanceRules.require(
                call.profileRevision() == revision
                        && call.price().configSignature().equals(signature),
                ErrorCode.VERSION_CONFLICT);
    }

    private static void callId(String callId) {
        GovernanceRules.require(
                callId != null && callId.matches("[A-Za-z0-9._:-]{8,64}"),
                ErrorCode.VALIDATION_ERROR);
    }

    private static boolean same(CallReservation c, TenantContext context, Reserve r) {
        return Objects.equals(c.memberId(), id(context.memberId()))
                && Objects.equals(c.turnId(), id(r.turnId()))
                && Objects.equals(c.jobId(), id(r.jobId()))
                && c.modelProfileId().equals(r.modelProfileId().value())
                && c.profileRevision() == r.profileRevision()
                && c.purpose().equals(r.purpose())
                && c.price().configSignature().equals(r.modelSignature())
                && c.price().estimatedInputTokens() == r.estimatedInputTokens()
                && c.maxOutputTokens() == r.maxOutputTokens();
    }

    private static String id(ResourceId id) {
        return id == null ? null : id.value();
    }

    private static ResourceId resource(String id) {
        return id == null ? null : new ResourceId(id);
    }

    private static Reservation view(CallReservation c) {
        return new Reservation(
                c.callId(), c.state(), c.maxOutputTokens(), c.reservationExpiresAt());
    }

    private static SettleResult result(CallReservation c) {
        return new SettleResult(c.callId(), c.state(), money(c.actualCost()), c.currency());
    }

    private static String money(BigDecimal cost) {
        return cost == null ? null : cost.setScale(8).toPlainString();
    }
}
