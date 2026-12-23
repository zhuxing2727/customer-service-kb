package com.zhuxing.cskb.identity.infrastructure.persistence.query;

import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.common.pagination.*;
import com.zhuxing.cskb.identity.api.IdentityFacade;
import com.zhuxing.cskb.identity.api.TenantAdministration.*;
import com.zhuxing.cskb.identity.application.gateway.*;
import com.zhuxing.cskb.identity.infrastructure.persistence.mapper.TenantMemberMapper;
import com.zhuxing.cskb.platform.api.CursorCodec;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;

public final class MybatisTenantDirectory implements TenantDirectoryGateway {
    private final TenantMemberMapper mapper;
    private final CursorCodec cursors;
    private final TenantExecution execution;

    public MybatisTenantDirectory(
            TenantMemberMapper mapper, CursorCodec cursors, TenantExecution execution) {
        this.mapper = mapper;
        this.cursors = cursors;
        this.execution = execution;
    }

    public List<IdentityFacade.Tenant> ownTenants(ResourceId user) {
        return mapper.findOwnTenants(user.value()).stream()
                .map(
                        row -> {
                            ResourceId tenant = new ResourceId(row.tenantId());
                            ResourceId member = new ResourceId(row.memberId());
                            return execution.within(
                                    tenant,
                                    member,
                                    () ->
                                            new IdentityFacade.Tenant(
                                                    tenant,
                                                    row.name(),
                                                    member,
                                                    List.copyOf(
                                                            mapper.permissions(
                                                                    tenant.value(),
                                                                    member.value()))));
                        })
                .toList();
    }

    public Membership membership(ResourceId user, ResourceId tenant) {
        String member = mapper.findMembership(tenant.value(), user.value());
        return member == null
                ? null
                : new Membership(
                        tenant,
                        new ResourceId(member),
                        List.copyOf(mapper.permissions(tenant.value(), member)));
    }

    public ResourceId userForMember(ResourceId tenant, ResourceId member) {
        var row = mapper.findMember(tenant.value(), member.value(), false);
        return row == null ? null : new ResourceId(row.userId());
    }

    public CurrentTenant currentTenant(ResourceId tenant, ResourceId member) {
        var row = mapper.currentTenant(tenant.value(), member.value());
        return row == null
                ? null
                : new CurrentTenant(
                        new ResourceId(row.id()),
                        row.name(),
                        row.status(),
                        row.timezone(),
                        jsonInteger(row.policy(), "schemaVersion", 1),
                        jsonInteger(row.policy(), "chatRetentionDays", 0),
                        jsonInteger(row.policy(), "backupRetentionDays", 35));
    }

    public MemberPage members(
            ResourceId tenant,
            ResourceId actor,
            String status,
            String keyword,
            String cursor,
            int size) {
        CursorScope scope = scope(tenant, actor, status, keyword);
        CursorPosition after = null, upper;
        if (cursor == null || cursor.isBlank()) {
            var top =
                    mapper.findMemberListUpperBound(
                            tenant.value(), status, keyword, normalize(keyword));
            if (top == null) return new MemberPage(List.of(), null);
            upper = new CursorPosition(top.createdAt(), new ResourceId(top.id()));
        } else {
            var window = cursors.decode(scope, cursor);
            after = window.after();
            upper = window.upperBound();
        }
        var found =
                mapper.listMemberRows(
                        tenant.value(),
                        status,
                        keyword,
                        normalize(keyword),
                        after == null ? null : after.createdAt(),
                        after == null ? null : after.id().value(),
                        upper.createdAt(),
                        upper.id().value(),
                        size + 1);
        var page = found.subList(0, Math.min(size, found.size()));
        var items = page.stream().map(row -> view(tenant, row)).toList();
        String next = null;
        if (found.size() > size) {
            var last = page.getLast();
            next =
                    cursors.encode(
                            scope,
                            new CursorWindow(
                                    new CursorPosition(
                                            last.createdAt(), new ResourceId(last.memberId())),
                                    upper));
        }
        return new MemberPage(List.copyOf(items), next);
    }

    public Member member(ResourceId tenant, ResourceId member) {
        var row = mapper.findMember(tenant.value(), member.value(), false);
        return row == null ? null : view(tenant, row);
    }

    private Member view(ResourceId tenant, TenantMemberMapper.MemberRow row) {
        return new Member(
                new ResourceId(row.memberId()),
                new MemberUser(new ResourceId(row.userId()), row.loginName(), row.displayName()),
                row.status(),
                mapper.roleIds(tenant.value(), row.memberId()).stream()
                        .map(ResourceId::new)
                        .toList(),
                row.version());
    }

    public List<Role> roles(ResourceId tenant) {
        return mapper.roles(tenant.value()).stream()
                .map(
                        row ->
                                new Role(
                                        new ResourceId(row.id()),
                                        row.code(),
                                        row.name(),
                                        List.copyOf(
                                                mapper.rolePermissions(tenant.value(), row.id()))))
                .toList();
    }

    private static String normalize(String value) {
        return value == null ? "" : value.strip().toLowerCase(Locale.ROOT);
    }

    private static int jsonInteger(String json, String key, int fallback) {
        var pattern =
                java.util.regex.Pattern.compile(
                                "\"" + java.util.regex.Pattern.quote(key) + "\"\\s*:\\s*(\\d+)")
                        .matcher(json);
        return pattern.find() ? Integer.parseInt(pattern.group(1)) : fallback;
    }

    private static CursorScope scope(
            ResourceId tenant, ResourceId actor, String status, String keyword) {
        try {
            String canonical =
                    "members|"
                            + tenant.value()
                            + "|"
                            + actor.value()
                            + "|"
                            + Objects.toString(status, "")
                            + "|"
                            + normalize(keyword);
            String fingerprint =
                    HexFormat.of()
                            .formatHex(
                                    MessageDigest.getInstance("SHA-256")
                                            .digest(canonical.getBytes(StandardCharsets.UTF_8)));
            return new CursorScope(new TenantContext(tenant, actor), fingerprint);
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA256_UNAVAILABLE");
        }
    }
}
