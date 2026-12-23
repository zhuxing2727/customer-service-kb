package com.zhuxing.cskb.governance.application.service;

import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.governance.api.GovernanceAdministration;
import com.zhuxing.cskb.governance.application.gateway.*;
import com.zhuxing.cskb.governance.domain.model.QuotaAccount;
import com.zhuxing.cskb.governance.domain.policy.GovernanceRules;
import com.zhuxing.cskb.governance.domain.repository.ModelLedgerRepository;
import java.math.BigDecimal;
import java.time.*;
import java.util.List;
import org.springframework.transaction.annotation.Transactional;

public class GovernanceAdministrationApplicationService implements GovernanceAdministration {
    private final ModelLedgerRepository ledger;
    private final GovernanceReadModel queries;
    private final GovernanceAccess access;
    private final GovernanceAudit audit;
    private final Clock clock;

    public GovernanceAdministrationApplicationService(
            ModelLedgerRepository ledger,
            GovernanceReadModel queries,
            GovernanceAccess access,
            GovernanceAudit audit,
            Clock clock) {
        this.ledger = ledger;
        this.queries = queries;
        this.access = access;
        this.audit = audit;
        this.clock = clock;
    }

    public List<Quota> quotas(TenantContext context, String billingPeriod) {
        access.requirePermission(context, "quota:manage");
        GovernanceRules.require(
                billingPeriod == null || billingPeriod.matches("[0-9]{4}-(0[1-9]|1[0-2])"),
                ErrorCode.VALIDATION_ERROR);
        YearMonth month =
                billingPeriod == null
                        ? YearMonth.now(clock.withZone(ZoneOffset.UTC))
                        : YearMonth.parse(billingPeriod);
        var values =
                ledger.quotas(
                        month.atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC),
                        month.plusMonths(1).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC));
        GovernanceRules.require(values.size() <= 100, ErrorCode.REQUEST_TOO_LARGE);
        return values.stream().map(this::view).toList();
    }

    @Transactional
    public Quota updateQuota(TenantContext context, ResourceId quotaId, QuotaUpdate update) {
        access.requirePermission(context, "quota:manage");
        GovernanceRules.require(
                update != null
                        && update.costLimit() != null
                        && update.costLimit().matches("[0-9]{1,10}\\.[0-9]{8}")
                        && update.rowVersion() >= 1,
                ErrorCode.VALIDATION_ERROR);
        var quota = ledger.quota(quotaId.value(), true);
        GovernanceRules.require(quota != null, ErrorCode.RESOURCE_UNAVAILABLE);
        GovernanceRules.require(
                quota.rowVersion() + 1 == update.rowVersion(), ErrorCode.VERSION_CONFLICT);
        BigDecimal cost = new BigDecimal(update.costLimit());
        GovernanceRules.limits(
                quota, update.requestLimit(), update.tokenLimit(), cost, update.concurrencyLimit());
        GovernanceRules.require(
                ledger.updateQuota(
                        quota,
                        update.requestLimit(),
                        update.tokenLimit(),
                        cost,
                        update.concurrencyLimit()),
                ErrorCode.VERSION_CONFLICT);
        audit.append(context, "QUOTA_UPDATED", "QUOTA", quotaId);
        return view(ledger.quota(quotaId.value(), false));
    }

    public List<Usage> usage(
            TenantContext context, Instant from, Instant to, ResourceId profile, String purpose) {
        access.requirePermission(context, "quota:manage");
        Instant end = to == null ? clock.instant() : to;
        Instant start = from == null ? end.minus(Duration.ofDays(7)) : from;
        range(start, end);
        if (purpose != null) {
            GovernanceRules.purpose(purpose);
        }
        return queries.usage(context, start, end, profile, purpose);
    }

    public AuditPage audits(TenantContext context, AuditFilter filter, String cursor) {
        access.requirePermission(context, "audit:read");
        Instant end = filter.to() == null ? clock.instant() : filter.to();
        Instant start = filter.from() == null ? end.minus(Duration.ofDays(7)) : filter.from();
        range(start, end);
        GovernanceRules.require(
                filter.action() == null || filter.action().matches("[A-Z][A-Z0-9_.:]{0,127}"),
                ErrorCode.VALIDATION_ERROR);
        GovernanceRules.require(
                filter.resourceType() == null
                        || filter.resourceType().matches("[A-Z][A-Z0-9_]{0,63}"),
                ErrorCode.VALIDATION_ERROR);
        GovernanceRules.require(
                filter.outcome() == null
                        || List.of("SUCCEEDED", "DENIED", "FAILED").contains(filter.outcome()),
                ErrorCode.VALIDATION_ERROR);
        return queries.audits(context, filter, cursor);
    }

    private static void range(Instant from, Instant to) {
        GovernanceRules.require(
                from.isBefore(to) && Duration.between(from, to).compareTo(Duration.ofDays(31)) <= 0,
                ErrorCode.VALIDATION_ERROR);
    }

    private Quota view(QuotaAccount q) {
        return new Quota(
                new ResourceId(q.id()),
                q.scopeType(),
                new ResourceId(q.scopeId()),
                q.periodStart(),
                q.periodEnd(),
                q.requestLimit(),
                q.tokenLimit(),
                q.costLimit().setScale(8).toPlainString(),
                q.reservedCost().setScale(8).toPlainString(),
                q.spentCost().setScale(8).toPlainString(),
                q.reservedTokens(),
                q.spentTokens(),
                q.spentRequests(),
                q.concurrencyLimit(),
                q.currency(),
                q.rowVersion() + 1);
    }
}
