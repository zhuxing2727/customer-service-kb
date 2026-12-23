package com.zhuxing.cskb.boot.http.tenant;

import com.zhuxing.cskb.boot.http.RequestMetadataProvider;
import com.zhuxing.cskb.boot.http.dto.ApiEnvelope;
import com.zhuxing.cskb.boot.security.AuthSettings;
import com.zhuxing.cskb.boot.security.TenantAccess;
import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.common.validation.InputLimits;
import com.zhuxing.cskb.identity.api.TenantAdministration;
import java.time.Clock;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@ConditionalOnProperty(name = "CSKB_AUTH_ENABLED", havingValue = "true")
public class TenantAdministrationController {
    public record UserDto(ResourceId userId, String loginName, String displayName) {}

    public record MemberDto(
            ResourceId memberId,
            UserDto user,
            String status,
            List<ResourceId> roleIds,
            long rowVersion) {}

    public record MemberPageDto(List<MemberDto> items, String nextCursor) {}

    public record RoleDto(ResourceId roleId, String code, String name, List<String> permissions) {}

    public record RetentionPolicy(
            int schemaVersion, int chatRetentionDays, int backupRetentionDays) {}

    public record TenantDto(
            ResourceId tenantId,
            String name,
            String status,
            String timezone,
            RetentionPolicy retentionPolicy) {}

    public record InvitationDto(
            ResourceId memberId,
            String status,
            String invitationUrl,
            java.time.Instant expiresAt) {}

    public record StatusUpdate(String status, long rowVersion) {}

    public record RoleUpdate(List<ResourceId> roleIds, long rowVersion) {}

    public record InvitationRequest(String loginName, List<ResourceId> roleIds) {}

    private final TenantAdministration administration;
    private final Clock clock;
    private final RequestMetadataProvider requestMetadata;
    private final AuthSettings settings;

    public TenantAdministrationController(
            TenantAdministration administration,
            Clock clock,
            RequestMetadataProvider requestMetadata,
            AuthSettings settings) {
        this.administration = administration;
        this.clock = clock;
        this.requestMetadata = requestMetadata;
        this.settings = settings;
    }

    private TenantContext tenant() {
        return TenantAccess.current();
    }

    private <T> ApiEnvelope<T> ok(T value) {
        return ApiEnvelope.success(value, requestMetadata.requestId(), clock);
    }

    @GetMapping("/api/v1/tenants/current")
    public ApiEnvelope<TenantDto> current() {
        var scope = tenant();
        TenantAdministration.CurrentTenant value =
                administration.currentTenant(scope.tenantId(), scope.memberId());
        return ok(
                new TenantDto(
                        value.tenantId(),
                        value.name(),
                        value.status(),
                        value.timezone(),
                        new RetentionPolicy(
                                value.schemaVersion(),
                                value.chatRetentionDays(),
                                value.backupRetentionDays())));
    }

    @GetMapping("/api/v1/members")
    public ApiEnvelope<MemberPageDto> members(
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "20") Integer pageSize) {
        TenantAccess.requirePermission("member:manage");
        var scope = tenant();
        var page =
                administration.members(
                        scope.tenantId(),
                        scope.memberId(),
                        status,
                        keyword,
                        cursor,
                        InputLimits.pageSize(pageSize));
        var rows =
                page.items().stream()
                        .map(
                                item ->
                                        new MemberDto(
                                                item.memberId(),
                                                new UserDto(
                                                        item.user().userId(),
                                                        item.user().loginName(),
                                                        item.user().displayName()),
                                                item.status(),
                                                item.roleIds(),
                                                item.rowVersion()))
                        .toList();
        return ok(new MemberPageDto(rows, page.nextCursor()));
    }

    @PostMapping("/api/v1/members/invitations")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiEnvelope<InvitationDto> invite(@RequestBody InvitationRequest request) {
        TenantAccess.requirePermission("member:manage");
        var scope = tenant();
        var result =
                administration.invite(
                        scope.tenantId(),
                        scope.memberId(),
                        request.loginName(),
                        request.roleIds(),
                        settings.origin);
        return ok(
                new InvitationDto(
                        result.memberId(),
                        result.status(),
                        result.invitationUrl(),
                        result.expiresAt()));
    }

    @PatchMapping("/api/v1/members/{memberId}")
    public ApiEnvelope<MemberDto> update(
            @PathVariable String memberId, @RequestBody StatusUpdate request) {
        TenantAccess.requirePermission("member:manage");
        var scope = tenant();
        var id = new ResourceId(memberId);
        var item =
                administration.updateMember(
                        scope.tenantId(),
                        scope.memberId(),
                        id,
                        request.status(),
                        request.rowVersion());
        return ok(
                new MemberDto(
                        item.memberId(),
                        new UserDto(
                                item.user().userId(),
                                item.user().loginName(),
                                item.user().displayName()),
                        item.status(),
                        item.roleIds(),
                        item.rowVersion()));
    }

    @GetMapping("/api/v1/roles")
    public ApiEnvelope<Map<String, List<RoleDto>>> roles() {
        TenantAccess.requirePermission("member:manage");
        var scope = tenant();
        var roles =
                administration.roles(scope.tenantId(), scope.memberId()).stream()
                        .map(
                                item ->
                                        new RoleDto(
                                                item.roleId(),
                                                item.code(),
                                                item.name(),
                                                item.permissions()))
                        .toList();
        return ok(Map.of("items", roles));
    }

    @PutMapping("/api/v1/members/{memberId}/roles")
    public ApiEnvelope<MemberDto> roles(
            @PathVariable String memberId, @RequestBody RoleUpdate request) {
        TenantAccess.requirePermission("member:manage");
        var scope = tenant();
        var id = new ResourceId(memberId);
        var item =
                administration.replaceRoles(
                        scope.tenantId(),
                        scope.memberId(),
                        id,
                        request.roleIds(),
                        request.rowVersion());
        return ok(
                new MemberDto(
                        item.memberId(),
                        new UserDto(
                                item.user().userId(),
                                item.user().loginName(),
                                item.user().displayName()),
                        item.status(),
                        item.roleIds(),
                        item.rowVersion()));
    }
}
