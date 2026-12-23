package com.zhuxing.cskb.boot.http.governance;

import com.zhuxing.cskb.boot.http.RequestMetadataProvider;
import com.zhuxing.cskb.boot.http.dto.ApiEnvelope;
import com.zhuxing.cskb.boot.security.*;
import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.error.*;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.governance.api.ModelCallService;
import java.time.Clock;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;

@RestController
@ConditionalOnProperty(
        name = {"CSKB_AUTH_ENABLED", "CSKB_BACKEND_ENABLED"},
        havingValue = "true")
@RequestMapping("/internal/v1/model-calls")
public class InternalModelCallController {
    private final ModelCallService calls;
    private final RequestMetadataProvider metadata;
    private final Clock clock;

    public InternalModelCallController(
            ModelCallService calls, RequestMetadataProvider metadata, Clock clock) {
        this.calls = calls;
        this.metadata = metadata;
        this.clock = clock;
    }

    @PostMapping("/reservations")
    public ApiEnvelope<ModelCallService.Reservation> reserve(
            @RequestBody ModelCallService.Reserve request) {
        var context = service();
        var claims = ServiceAccess.current();
        if (!Objects.equals(request.turnId(), claim(claims, "turnId"))
                || !Objects.equals(request.jobId(), claim(claims, "jobId"))) {
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        }
        return ok(calls.reserve(context, request));
    }

    @PostMapping("/{callId}/dispatch")
    public ApiEnvelope<ModelCallService.DispatchResult> dispatch(
            @PathVariable("callId") String callId, @RequestBody ModelCallService.Dispatch request) {
        var context = owner(callId);
        return ok(calls.dispatch(context, callId, request));
    }

    @GetMapping("/{callId}")
    public ApiEnvelope<ModelCallService.State> status(@PathVariable("callId") String callId) {
        var context = owner(callId);
        return ok(calls.status(context, callId));
    }

    @PostMapping("/{callId}/settle")
    public ApiEnvelope<ModelCallService.SettleResult> settle(
            @PathVariable("callId") String callId, @RequestBody ModelCallService.Settle request) {
        var context = owner(callId);
        return ok(calls.settle(context, callId, request));
    }

    private TenantContext owner(String callId) {
        var context = service();
        var claims = ServiceAccess.current();
        calls.requireOwner(context, callId, claim(claims, "turnId"), claim(claims, "jobId"));
        return context;
    }

    private TenantContext service() {
        var claims = ServiceAccess.current();
        var context = TenantAccess.current();
        if (context.memberId() != null
                || !Objects.equals(claims.get("tenantId"), context.tenantId().value())
                || !(claims.get("scope") instanceof List<?> scopes)
                || !scopes.contains("model:call")) {
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        }
        return context;
    }

    private static ResourceId claim(Map<String, Object> claims, String name) {
        Object value = claims.get(name);
        if (value == null) {
            return null;
        }
        if (!(value instanceof String text)) {
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        }
        return new ResourceId(text);
    }

    private <T> ApiEnvelope<T> ok(T data) {
        return ApiEnvelope.success(data, metadata.requestId(), clock);
    }
}
