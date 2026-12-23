package com.zhuxing.cskb.governance.application.service;

import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.IdGenerator;
import com.zhuxing.cskb.governance.api.ConcurrencyLeaseService;
import com.zhuxing.cskb.governance.application.gateway.GovernanceAccess;
import com.zhuxing.cskb.governance.application.gateway.ModelCallOwnership;
import com.zhuxing.cskb.governance.domain.model.LeaseSlot;
import com.zhuxing.cskb.governance.domain.policy.GovernanceRules;
import com.zhuxing.cskb.governance.domain.repository.*;
import java.time.*;
import java.util.*;
import org.springframework.transaction.annotation.Transactional;

public class ConcurrencyLeaseApplicationService implements ConcurrencyLeaseService {
    private final ConcurrencyRepository repository;
    private final ModelLedgerRepository ledger;
    private final GovernanceAccess access;
    private final IdGenerator ids;
    private final Clock clock;
    private final String environment;
    private final ModelCallOwnership ownership;

    public ConcurrencyLeaseApplicationService(
            ConcurrencyRepository repository,
            ModelLedgerRepository ledger,
            GovernanceAccess access,
            IdGenerator ids,
            Clock clock,
            String environment,
            ModelCallOwnership ownership) {
        if (environment == null || !environment.matches("[A-Za-z0-9_-]{1,64}")) {
            throw new IllegalArgumentException("INVALID_ENVIRONMENT");
        }
        this.repository = repository;
        this.ledger = ledger;
        this.access = access;
        this.ids = ids;
        this.clock = clock;
        this.environment = environment;
        this.ownership = ownership;
    }

    @Override
    @Transactional
    public Lease acquire(TenantContext context, Acquire request) {
        access.requireTenant(context);
        GovernanceRules.require(
                request != null
                        && request.ownerInstance() != null
                        && request.ownerInstance().matches("[A-Za-z0-9_.:-]{1,128}"),
                ErrorCode.VALIDATION_ERROR);
        GovernanceRules.owner(id(request.turnId()), id(request.jobId()));
        context = effective(context, request.turnId(), request.jobId());
        Instant now = clock.instant();
        Instant expiry = now.plusSeconds(15);
        String token = UUID.randomUUID().toString();
        String envScope = "environment:" + environment;
        repository.lockEnvironment(envScope);
        var quotas =
                ledger.lockCurrentQuotas(context.tenantId().value(), id(context.memberId()), now);
        GovernanceRules.require(
                quotas.size() == (context.memberId() == null ? 1 : 2)
                        && quotas.stream().allMatch(q -> q.enabled()),
                ErrorCode.QUOTA_EXCEEDED);
        var slots = new ArrayList<Slot>();
        slots.add(
                claim(context, request, token, envScope, 20, now, expiry, ErrorCode.SERVICE_BUSY));
        int tenantLimit = Math.min(10, quotas.getFirst().concurrencyLimit());
        slots.add(
                claim(
                        context,
                        request,
                        token,
                        "tenant:" + context.tenantId(),
                        tenantLimit,
                        now,
                        expiry,
                        ErrorCode.RATE_LIMITED));
        if (context.memberId() != null) {
            int memberLimit = Math.min(2, quotas.get(1).concurrencyLimit());
            slots.add(
                    claim(
                            context,
                            request,
                            token,
                            "member:" + context.memberId(),
                            memberLimit,
                            now,
                            expiry,
                            ErrorCode.RATE_LIMITED));
        }
        return new Lease(token, expiry, slots);
    }

    private Slot claim(
            TenantContext context,
            Acquire request,
            String token,
            String scope,
            int limit,
            Instant now,
            Instant expiry,
            ErrorCode error) {
        GovernanceRules.require(limit > 0 && repository.activeCount(scope, now) < limit, error);
        for (int number = 1; number <= limit; number++) {
            var row =
                    new LeaseSlot(
                            ids.next().value(),
                            context.tenantId().value(),
                            id(request.turnId()),
                            id(request.jobId()),
                            scope,
                            number,
                            request.ownerInstance(),
                            token,
                            expiry,
                            now);
            if (repository.claim(row, now)) {
                return new Slot(scope, number);
            }
        }
        throw new com.zhuxing.cskb.common.error.BusinessException(error);
    }

    @Override
    @Transactional
    public Lease renew(TenantContext context, String token) {
        access.requireTenant(context);
        validateToken(token);
        var slots = repository.slots(context.tenantId().value(), token, true);
        GovernanceRules.require(
                complete(context, slots, clock.instant()), ErrorCode.VERSION_CONFLICT);
        Instant expiry = clock.instant().plusSeconds(15);
        GovernanceRules.require(
                repository.renew(context.tenantId().value(), token, clock.instant(), expiry)
                        == slots.size(),
                ErrorCode.VERSION_CONFLICT);
        return new Lease(
                token,
                expiry,
                slots.stream().map(s -> new Slot(s.scopeKey(), s.slotNo())).toList());
    }

    @Override
    public boolean valid(TenantContext context, String token) {
        access.requireTenant(context);
        validateToken(token);
        return complete(
                context,
                repository.slots(context.tenantId().value(), token, false),
                clock.instant());
    }

    @Override
    public void requireValid(TenantContext context, String token) {
        GovernanceRules.require(valid(context, token), ErrorCode.VERSION_CONFLICT);
    }

    @Override
    @Transactional
    public boolean release(TenantContext context, String token) {
        access.requireTenant(context);
        validateToken(token);
        return repository.release(context.tenantId().value(), token) > 0;
    }

    private boolean complete(TenantContext context, List<LeaseSlot> slots, Instant now) {
        if (slots.isEmpty()) {
            return false;
        }
        var first = slots.getFirst();
        context = effective(context, resource(first.turnId()), resource(first.jobId()));
        var verified = context;
        var expected = new HashSet<String>();
        expected.add("environment:" + environment);
        expected.add("tenant:" + context.tenantId());
        if (context.memberId() != null) {
            expected.add("member:" + context.memberId());
        }
        return slots.size() == expected.size()
                && slots.stream()
                        .allMatch(
                                s ->
                                        s.expiresAt().isAfter(now)
                                                && s.tenantId().equals(verified.tenantId().value()))
                && slots.stream()
                        .map(LeaseSlot::scopeKey)
                        .collect(java.util.stream.Collectors.toSet())
                        .equals(expected);
    }

    private TenantContext effective(
            TenantContext context,
            com.zhuxing.cskb.common.id.ResourceId turn,
            com.zhuxing.cskb.common.id.ResourceId job) {
        var member = ownership.requireOwner(context, turn, job);
        GovernanceRules.require(
                context.memberId() == null || context.memberId().equals(member),
                ErrorCode.RESOURCE_UNAVAILABLE);
        return new TenantContext(context.tenantId(), member, context.permissions());
    }

    private static com.zhuxing.cskb.common.id.ResourceId resource(String id) {
        return id == null ? null : new com.zhuxing.cskb.common.id.ResourceId(id);
    }

    private static void validateToken(String token) {
        GovernanceRules.require(
                token != null && token.matches("[a-f0-9-]{36}"), ErrorCode.VALIDATION_ERROR);
    }

    private static String id(com.zhuxing.cskb.common.id.ResourceId id) {
        return id == null ? null : id.value();
    }
}
