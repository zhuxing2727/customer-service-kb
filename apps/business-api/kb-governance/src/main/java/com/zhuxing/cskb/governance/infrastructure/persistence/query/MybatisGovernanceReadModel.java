package com.zhuxing.cskb.governance.infrastructure.persistence.query;

import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.common.pagination.*;
import com.zhuxing.cskb.governance.api.GovernanceAdministration.*;
import com.zhuxing.cskb.governance.application.gateway.GovernanceReadModel;
import com.zhuxing.cskb.governance.domain.policy.GovernanceRules;
import com.zhuxing.cskb.governance.infrastructure.persistence.entity.GovernanceAuditReadEntity;
import com.zhuxing.cskb.governance.infrastructure.persistence.mapper.GovernanceQueryMapper;
import com.zhuxing.cskb.platform.api.CursorCodec;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

public final class MybatisGovernanceReadModel implements GovernanceReadModel {
    private final GovernanceQueryMapper mapper;
    private final CursorCodec cursors;
    private final Clock clock;

    public MybatisGovernanceReadModel(
            GovernanceQueryMapper mapper, CursorCodec cursors, Clock clock) {
        this.mapper = mapper;
        this.cursors = cursors;
        this.clock = clock;
    }

    public List<Usage> usage(
            TenantContext context, Instant from, Instant to, ResourceId profile, String purpose) {
        var rows = mapper.usage(from, to, id(profile), purpose);
        GovernanceRules.require(rows.size() <= 100, ErrorCode.REQUEST_TOO_LARGE);
        return rows.stream()
                .map(
                        r ->
                                new Usage(
                                        r.date,
                                        new ResourceId(r.modelProfileId),
                                        r.purpose,
                                        r.inputTokens,
                                        r.outputTokens,
                                        r.knownCost.setScale(8).toPlainString(),
                                        r.reservedUnknownCost.setScale(8).toPlainString(),
                                        r.unknownCallCount,
                                        r.currency))
                .toList();
    }

    public AuditPage audits(TenantContext context, AuditFilter filter, String cursor) {
        var scope = new CursorScope(context, fingerprint(filter));
        CursorWindow window = cursor == null ? null : cursors.decode(scope, cursor);
        var upper =
                window == null
                        ? new CursorPosition(
                                clock.instant().truncatedTo(ChronoUnit.MILLIS),
                                new ResourceId("18446744073709551615"))
                        : window.upperBound();
        Instant end = filter.to() == null ? upper.createdAt() : filter.to();
        Instant start = filter.from() == null ? end.minus(Duration.ofDays(7)) : filter.from();
        var rows =
                mapper.audits(
                        start,
                        end,
                        filter.action(),
                        id(filter.actorMemberId()),
                        filter.resourceType(),
                        "SUCCEEDED".equals(filter.outcome()) ? "SUCCESS" : filter.outcome(),
                        window == null ? null : window.after().createdAt(),
                        window == null ? null : window.after().id().value(),
                        upper.createdAt(),
                        upper.id().value());
        boolean more = rows.size() > 100;
        var page = rows.subList(0, Math.min(100, rows.size()));
        String next = null;
        if (more) {
            var last = page.getLast();
            next =
                    cursors.encode(
                            scope,
                            new CursorWindow(
                                    new CursorPosition(last.createdAt, new ResourceId(last.id)),
                                    upper));
        }
        return new AuditPage(page.stream().map(this::view).toList(), next);
    }

    private Audit view(GovernanceAuditReadEntity e) {
        return new Audit(
                new ResourceId(e.id),
                e.actorType,
                resource(e.actorMemberId),
                e.action,
                e.resourceType,
                resource(e.resourceId),
                "SUCCESS".equals(e.outcome) ? "SUCCEEDED" : e.outcome,
                e.occurredAt);
    }

    private static String fingerprint(AuditFilter filter) {
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(
                                            ("governance/audits/v1:" + filter)
                                                    .getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static String id(ResourceId id) {
        return id == null ? null : id.value();
    }

    private static ResourceId resource(String id) {
        return id == null ? null : new ResourceId(id);
    }
}
