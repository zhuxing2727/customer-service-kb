package com.zhuxing.cskb.governance.application.service;

import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.governance.api.ModelGovernance;
import com.zhuxing.cskb.governance.application.gateway.*;
import com.zhuxing.cskb.governance.domain.model.*;
import com.zhuxing.cskb.governance.domain.policy.GovernanceRules;
import com.zhuxing.cskb.governance.domain.repository.ModelPolicyRepository;
import java.util.List;
import org.springframework.transaction.annotation.Transactional;

public class ModelGovernanceApplicationService implements ModelGovernance {
    private final ModelPolicyRepository repository;
    private final GovernanceAccess access;
    private final ApprovedModelCatalog catalog;
    private final GovernanceAudit audit;

    public ModelGovernanceApplicationService(
            ModelPolicyRepository repository,
            GovernanceAccess access,
            ApprovedModelCatalog catalog,
            GovernanceAudit audit) {
        this.repository = repository;
        this.access = access;
        this.catalog = catalog;
        this.audit = audit;
    }

    @Override
    public List<Profile> profiles(TenantContext context) {
        access.requirePermission(context, "model:configure");
        return repository.profiles().stream()
                .filter(p -> "ACTIVE".equals(p.status()))
                .filter(p -> listedApproval(context, p))
                .map(this::view)
                .toList();
    }

    @Override
    public Policy policy(TenantContext context) {
        access.requireTenant(context);
        return view(repository.policy(context.tenantId().value(), false));
    }

    @Override
    @Transactional
    public Policy updatePolicy(TenantContext context, PolicyUpdate update) {
        access.requirePermission(context, "model:configure");
        GovernanceRules.require(
                update != null && update.chatProfileId() != null && update.revision() > 0,
                ErrorCode.VALIDATION_ERROR);
        var policy = repository.policy(context.tenantId().value(), true);
        GovernanceRules.require(
                policy != null && policy.modelPolicyRevision() == update.revision(),
                ErrorCode.VERSION_CONFLICT);
        approved(context, update.chatProfileId(), "CHAT");
        if (update.rerankProfileId() != null) {
            approved(context, update.rerankProfileId(), "RERANK");
        }
        GovernanceRules.require(
                repository.updatePolicy(
                        context.tenantId().value(),
                        update.revision(),
                        update.chatProfileId().value(),
                        id(update.rerankProfileId())),
                ErrorCode.VERSION_CONFLICT);
        audit.append(context, "MODEL_POLICY_UPDATED", "TENANT", context.tenantId());
        return policy(context);
    }

    @Override
    public Profile requireEmbeddingProfile(TenantContext context, ResourceId profileId) {
        access.requireTenant(context);
        GovernanceRules.require(profileId != null, ErrorCode.VALIDATION_ERROR);
        var profile = approved(context, profileId, "EMBEDDING");
        GovernanceRules.profile(
                profile,
                profile.profileRevision(),
                profile.configSignature(),
                "DOCUMENT_EMBEDDING");
        return view(profile);
    }

    @Override
    public Profile requireProfile(
            TenantContext context, ResourceId id, int revision, String signature, String purpose) {
        access.requireTenant(context);
        var profile = repository.profile(id.value());
        GovernanceRules.profile(profile, revision, signature, purpose);
        approved(context, id, GovernanceRules.modelType(purpose));
        var policy = repository.policy(context.tenantId().value(), false);
        GovernanceRules.require(policy != null, ErrorCode.RESOURCE_UNAVAILABLE);
        String selected =
                switch (purpose) {
                    case "CHAT", "REWRITE" -> policy.defaultChatProfileId();
                    case "RERANK" -> policy.defaultRerankProfileId();
                    default -> policy.activeEmbeddingProfileId();
                };
        GovernanceRules.require(id.value().equals(selected), ErrorCode.RESOURCE_UNAVAILABLE);
        return view(profile);
    }

    private boolean listedApproval(TenantContext context, ControlledProfile profile) {
        try {
            approved(context, new ResourceId(profile.id()), profile.modelType());
            return true;
        } catch (com.zhuxing.cskb.common.error.BusinessException rejected) {
            if (rejected.code() == ErrorCode.RESOURCE_UNAVAILABLE
                    || rejected.code() == ErrorCode.FEATURE_DISABLED) {
                return false;
            }
            throw rejected;
        }
    }

    private ControlledProfile approved(TenantContext context, ResourceId id, String type) {
        var profile = repository.profile(id.value());
        GovernanceRules.require(
                profile != null
                        && "ACTIVE".equals(profile.status())
                        && type.equals(profile.modelType()),
                ErrorCode.RESOURCE_UNAVAILABLE);
        var approval = catalog.requireApproved(context.tenantId(), id, profile.profileRevision());
        GovernanceRules.require(
                approval != null
                        && profile.configSignature().equals(approval.configSignature())
                        && profile.modelType().equals(approval.modelType())
                        && java.util.Objects.equals(
                                profile.embeddingDimension(), approval.dimension()),
                ErrorCode.FEATURE_DISABLED);
        return profile;
    }

    private Profile view(ControlledProfile p) {
        return new Profile(
                new ResourceId(p.id()),
                p.name(),
                p.modelType(),
                p.providerCode(),
                p.modelName(),
                p.profileRevision(),
                p.maxInputTokens(),
                p.maxOutputTokens(),
                p.embeddingDimension(),
                p.configSignature());
    }

    private Policy view(TenantModelPolicy p) {
        GovernanceRules.require(
                p != null && p.defaultChatProfileId() != null, ErrorCode.FEATURE_DISABLED);
        return new Policy(
                new ResourceId(p.defaultChatProfileId()),
                resource(p.defaultRerankProfileId()),
                p.modelPolicyRevision(),
                false,
                p.defaultRerankProfileId() != null);
    }

    private static String id(ResourceId id) {
        return id == null ? null : id.value();
    }

    private static ResourceId resource(String id) {
        return id == null ? null : new ResourceId(id);
    }
}
