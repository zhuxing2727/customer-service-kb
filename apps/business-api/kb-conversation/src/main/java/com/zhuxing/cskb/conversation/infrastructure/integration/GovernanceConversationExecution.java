package com.zhuxing.cskb.conversation.infrastructure.integration;

import com.fasterxml.jackson.databind.*;
import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.error.*;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.conversation.application.gateway.*;
import com.zhuxing.cskb.conversation.domain.model.TurnExecution;
import com.zhuxing.cskb.conversation.domain.policy.EvidencePolicy;
import com.zhuxing.cskb.conversation.domain.repository.TurnExecutionRepository;
import com.zhuxing.cskb.governance.api.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/**
 * Uses the same deployment catalog as governance. No administrator permission is added to callers.
 */
public final class GovernanceConversationExecution
        implements ConversationExecutionGateway, AutoCloseable {
    private final java.util.concurrent.ScheduledExecutorService heartbeat =
            java.util.concurrent.Executors.newScheduledThreadPool(
                    2,
                    r -> {
                        var t = new Thread(r, "conversation-lease-heartbeat");
                        t.setDaemon(true);
                        return t;
                    });
    private final ModelGovernance models;
    private final ModelCallService calls;
    private final ConcurrencyLeaseService leases;
    private final TurnExecutionRepository states;
    private final JsonNode catalog;
    private final String instance;
    private final ObjectMapper json;

    public GovernanceConversationExecution(
            ModelGovernance models,
            ModelCallService calls,
            ConcurrencyLeaseService leases,
            TurnExecutionRepository states,
            String catalog,
            String instance,
            ObjectMapper json) {
        this.models = models;
        this.calls = calls;
        this.leases = leases;
        this.states = states;
        this.instance = instance;
        this.json = json;
        try {
            this.catalog = json.readTree(catalog);
            if (!this.catalog.isArray())
                throw new IllegalArgumentException("INVALID_MODEL_CATALOG");
        } catch (java.io.IOException invalid) {
            throw new IllegalArgumentException("INVALID_MODEL_CATALOG");
        }
    }

    public ModelGovernance.Profile selected(ExecutionContext c, String purpose) {
        ResourceId selected =
                "CHAT".equals(purpose) ? models.policy(c.tenant()).chatProfileId() : null;
        for (var entry : catalog) {
            if (!entry.path("tenantId").asText().equals(c.tenant().tenantId().value())) continue;
            if (!entry.path("modelType")
                    .asText()
                    .equals("CHAT".equals(purpose) ? "CHAT" : "EMBEDDING")) continue;
            var profileId = new ResourceId(entry.path("profileId").asText());
            if (selected != null && !selected.equals(profileId)) continue;
            try {
                return models.requireProfile(
                        c.tenant(),
                        profileId,
                        entry.required("revision").intValue(),
                        entry.required("configSignature").textValue(),
                        purpose);
            } catch (BusinessException rejected) {
                if (selected != null || rejected.code() != ErrorCode.RESOURCE_UNAVAILABLE)
                    throw rejected;
            }
        }
        throw new BusinessException(ErrorCode.FEATURE_DISABLED);
    }

    @Override
    public Plan plan(ExecutionContext c) {
        var profile = selected(c, "CHAT");
        int output = Math.min(2000, Objects.requireNonNullElse(profile.maxOutputTokens(), 0));
        if (output < 1 || profile.maxInputTokens() < output + 1500)
            throw new BusinessException(ErrorCode.FEATURE_DISABLED);
        var entry = find(c, profile.profileId(), profile.profileRevision());
        var inputPrice = new BigDecimal(entry.required("inputPerMillion").asText());
        var outputPrice = new BigDecimal(entry.required("outputPerMillion").asText());
        BigDecimal reserve =
                inputPrice
                        .multiply(BigDecimal.valueOf(profile.maxInputTokens()))
                        .add(outputPrice.multiply(BigDecimal.valueOf(output)))
                        .divide(BigDecimal.valueOf(1000000), 8, RoundingMode.CEILING);
        return new Plan(
                profile.profileId(),
                profile.profileRevision(),
                profile.configSignature(),
                "rag-v1",
                output,
                reserve,
                entry.required("currency").textValue());
    }

    private JsonNode find(ExecutionContext c, ResourceId id, int revision) {
        for (var e : catalog)
            if (e.path("tenantId").asText().equals(c.tenant().tenantId().value())
                    && e.path("profileId").asText().equals(id.value())
                    && e.path("revision").intValue() == revision) return e;
        throw new BusinessException(ErrorCode.FEATURE_DISABLED);
    }

    @Override
    public void reserve(ExecutionContext c, ResourceId turn, Plan p) {
        var profile =
                models.requireProfile(
                        c.tenant(),
                        p.modelProfileId(),
                        p.profileRevision(),
                        p.chatProfileSignature(),
                        "CHAT");
        String callId = "chat." + UUID.randomUUID();
        calls.reserve(
                c.tenant(),
                new ModelCallService.Reserve(
                        callId,
                        turn,
                        null,
                        "CHAT",
                        p.modelProfileId(),
                        p.profileRevision(),
                        p.chatProfileSignature(),
                        profile.maxInputTokens(),
                        p.maxTokens()));
        var lease =
                leases.acquire(
                        c.tenant(), new ConcurrencyLeaseService.Acquire(turn, null, instance));
        states.save(
                c.tenant().tenantId(),
                turn,
                new TurnExecution(
                        p.modelProfileId(),
                        p.profileRevision(),
                        p.chatProfileSignature(),
                        p.promptVersion(),
                        p.maxTokens(),
                        p.currency(),
                        callId,
                        lease.token()));
    }

    @Override
    public Plan pinnedPlan(ExecutionContext c, ResourceId turn) {
        var s = states.load(c.tenant().tenantId(), turn);
        return new Plan(
                s.modelProfileId(),
                s.profileRevision(),
                s.chatProfileSignature(),
                s.promptVersion(),
                s.maxTokens(),
                BigDecimal.ZERO,
                s.currency());
    }

    @Override
    public String prepareDispatch(ExecutionContext c, ResourceId turn) {
        var s = states.load(c.tenant().tenantId(), turn);
        calls.requireOwner(c.tenant(), s.callId(), turn, null);
        checkAndRenew(c, turn);
        models.requireProfile(
                c.tenant(),
                s.modelProfileId(),
                s.profileRevision(),
                s.chatProfileSignature(),
                "CHAT");
        if (!"RESERVED".equals(calls.status(c.tenant(), s.callId()).reservationState()))
            throw new BusinessException(ErrorCode.VERSION_CONFLICT);
        return s.callId();
    }

    @Override
    public void checkAndRenew(ExecutionContext c, ResourceId turn) {
        var s = states.load(c.tenant().tenantId(), turn);
        leases.requireValid(c.tenant(), s.leaseToken());
        leases.renew(c.tenant(), s.leaseToken());
    }

    @Override
    public Watch watch(ExecutionContext c, ResourceId turn, Runnable verify, Runnable lost) {
        var task =
                heartbeat.scheduleAtFixedRate(
                        () -> {
                            try (var scope =
                                    com.zhuxing.cskb.platform.infrastructure.context
                                            .ExecutionContexts.open(c)) {
                                verify.run();
                            } catch (RuntimeException failure) {
                                lost.run();
                            }
                        },
                        5,
                        5,
                        java.util.concurrent.TimeUnit.SECONDS);
        return () -> task.cancel(false);
    }

    @Override
    public void close() {
        heartbeat.shutdownNow();
    }

    @Override
    public void settle(ExecutionContext c, ResourceId turn, AiGenerationGateway.Usage usage) {
        var s = states.load(c.tenant().tenantId(), turn);
        var state = calls.status(c.tenant(), s.callId());
        if (Set.of("SETTLED", "RECONCILED", "EXPIRED_RELEASED", "RESERVED")
                .contains(state.reservationState())) return;
        var u =
                usage == null
                        ? new AiGenerationGateway.Usage(s.callId(), null, null, "UNKNOWN", null)
                        : usage;
        if (!s.callId().equals(u.callId())) throw new BusinessException(ErrorCode.EVIDENCE_INVALID);
        var payload = new TreeMap<String, Object>();
        payload.put("providerRequestId", u.providerRequestId());
        payload.put("usageStatus", u.usageStatus());
        payload.put("inputTokens", u.inputTokens());
        payload.put("outputTokens", u.outputTokens());
        payload.put("profileRevision", s.profileRevision());
        payload.put("modelSignature", s.chatProfileSignature());
        try {
            String hash = EvidencePolicy.hash(json.writeValueAsString(payload));
            calls.settle(
                    c.tenant(),
                    s.callId(),
                    new ModelCallService.Settle(
                            hash,
                            u.providerRequestId(),
                            u.usageStatus(),
                            u.inputTokens(),
                            u.outputTokens(),
                            s.profileRevision(),
                            s.chatProfileSignature()));
        } catch (java.io.IOException invalid) {
            throw new IllegalStateException("USAGE_ENCODING_FAILED", invalid);
        }
    }

    @Override
    public void releaseUndispatched(ExecutionContext c, ResourceId turn) {
        calls.releaseUndispatched(c.tenant(), states.load(c.tenant().tenantId(), turn).callId());
    }

    @Override
    public void releaseLease(ExecutionContext c, ResourceId turn) {
        leases.release(c.tenant(), states.load(c.tenant().tenantId(), turn).leaseToken());
    }
}
