package com.zhuxing.cskb.boot.http.governance;

import com.zhuxing.cskb.boot.http.RequestMetadataProvider;
import com.zhuxing.cskb.boot.http.dto.ApiEnvelope;
import com.zhuxing.cskb.boot.security.TenantAccess;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.governance.api.*;
import java.time.*;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;

@RestController
@ConditionalOnProperty(
        name = {"CSKB_AUTH_ENABLED", "CSKB_BACKEND_ENABLED"},
        havingValue = "true")
@RequestMapping("/api/v1/admin")
public class GovernanceController {
    public record Items<T>(List<T> items) {}

    private final ModelGovernance models;
    private final GovernanceAdministration administration;
    private final RequestMetadataProvider metadata;
    private final Clock clock;

    public GovernanceController(
            ModelGovernance models,
            GovernanceAdministration administration,
            RequestMetadataProvider metadata,
            Clock clock) {
        this.models = models;
        this.administration = administration;
        this.metadata = metadata;
        this.clock = clock;
    }

    @GetMapping("/model-profiles")
    public ApiEnvelope<Items<ModelGovernance.Profile>> profiles() {
        TenantAccess.requirePermission("model:configure");
        return ok(new Items<>(models.profiles(TenantAccess.current())));
    }

    @PutMapping("/model-policy")
    public ApiEnvelope<ModelGovernance.Policy> policy(
            @RequestBody ModelGovernance.PolicyUpdate request) {
        TenantAccess.requirePermission("model:configure");
        return ok(models.updatePolicy(TenantAccess.current(), request));
    }

    @GetMapping("/quotas")
    public ApiEnvelope<Items<GovernanceAdministration.Quota>> quotas(
            @RequestParam(name = "billingPeriod", required = false) String billingPeriod) {
        TenantAccess.requirePermission("quota:manage");
        return ok(new Items<>(administration.quotas(TenantAccess.current(), billingPeriod)));
    }

    @PutMapping("/quotas/{id}")
    public ApiEnvelope<GovernanceAdministration.Quota> updateQuota(
            @PathVariable("id") String id,
            @RequestBody GovernanceAdministration.QuotaUpdate request) {
        TenantAccess.requirePermission("quota:manage");
        return ok(administration.updateQuota(TenantAccess.current(), new ResourceId(id), request));
    }

    @GetMapping("/usage")
    public ApiEnvelope<Items<GovernanceAdministration.Usage>> usage(
            @RequestParam(name = "from", required = false) Instant from,
            @RequestParam(name = "to", required = false) Instant to,
            @RequestParam(name = "modelProfileId", required = false) String profileId,
            @RequestParam(name = "purpose", required = false) String purpose) {
        TenantAccess.requirePermission("quota:manage");
        return ok(
                new Items<>(
                        administration.usage(
                                TenantAccess.current(), from, to, resource(profileId), purpose)));
    }

    @GetMapping("/audits")
    public ApiEnvelope<GovernanceAdministration.AuditPage> audits(
            @RequestParam(name = "from", required = false) Instant from,
            @RequestParam(name = "to", required = false) Instant to,
            @RequestParam(name = "action", required = false) String action,
            @RequestParam(name = "actorMemberId", required = false) String member,
            @RequestParam(name = "resourceType", required = false) String resourceType,
            @RequestParam(name = "outcome", required = false) String outcome,
            @RequestParam(name = "cursor", required = false) String cursor) {
        TenantAccess.requirePermission("audit:read");
        return ok(
                administration.audits(
                        TenantAccess.current(),
                        new GovernanceAdministration.AuditFilter(
                                from, to, action, resource(member), resourceType, outcome),
                        cursor));
    }

    private <T> ApiEnvelope<T> ok(T data) {
        return ApiEnvelope.success(data, metadata.requestId(), clock);
    }

    private static ResourceId resource(String id) {
        return id == null ? null : new ResourceId(id);
    }
}
