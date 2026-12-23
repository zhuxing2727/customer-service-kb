package com.zhuxing.cskb.governance.application.service;

import static org.junit.jupiter.api.Assertions.*;

import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.governance.api.ModelGovernance;
import com.zhuxing.cskb.governance.application.gateway.ApprovedModelCatalog;
import com.zhuxing.cskb.governance.application.gateway.GovernanceAccess;
import com.zhuxing.cskb.governance.domain.model.ControlledProfile;
import com.zhuxing.cskb.governance.domain.model.TenantModelPolicy;
import com.zhuxing.cskb.governance.domain.repository.ModelPolicyRepository;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class EmbeddingProfileSelectionTest {
    private static final ResourceId TARGET = new ResourceId("2102");
    private static final String SIGNATURE = "a".repeat(64);
    private final TenantContext worker = new TenantContext(new ResourceId("1000"), null);
    private ControlledProfile profile;
    private ApprovedModelCatalog.Approval approval;
    private String selected;
    private int tenantChecks;
    private int policyReads;
    private int approvals;
    private ModelGovernance service;

    @BeforeEach
    void setup() {
        profile = profile("EMBEDDING", "ACTIVE", 8000, null, 1536);
        approval = approval(SIGNATURE, "EMBEDDING", 1536);
        selected = "2101";
        var repository =
                (ModelPolicyRepository)
                        Proxy.newProxyInstance(
                                getClass().getClassLoader(),
                                new Class<?>[] {ModelPolicyRepository.class},
                                (proxy, method, args) -> {
                                    switch (method.getName()) {
                                        case "profile":
                                            assertEquals(TARGET.value(), args[0]);
                                            return profile;
                                        case "policy":
                                            assertEquals(worker.tenantId().value(), args[0]);
                                            assertEquals(false, args[1]);
                                            policyReads++;
                                            return new TenantModelPolicy(
                                                    "1000", "2100", null, selected, 1);
                                        default:
                                            throw new AssertionError(method.getName());
                                    }
                                });
        GovernanceAccess access =
                new GovernanceAccess() {
                    public void requireTenant(TenantContext context) {
                        assertEquals(worker, context);
                        tenantChecks++;
                    }

                    public void requirePermission(TenantContext context, String permission) {
                        throw new AssertionError("Embedding targets do not require administration");
                    }
                };
        service =
                new ModelGovernanceApplicationService(
                        repository,
                        access,
                        (tenant, id, revision) -> {
                            assertEquals(worker.tenantId(), tenant);
                            assertEquals(TARGET, id);
                            assertEquals(7, revision);
                            approvals++;
                            return approval;
                        },
                        (context, action, type, id) -> {
                            throw new AssertionError("Profile reads do not write audit events");
                        });
    }

    @Test
    void serviceMayReadApprovedTargetWithoutAdministrationOrCurrentSelection() {
        var result = service.requireEmbeddingProfile(worker, TARGET);
        assertEquals(TARGET, result.profileId());
        assertEquals("EMBEDDING", result.modelType());
        assertEquals(7, result.profileRevision());
        assertEquals(1536, result.embeddingDimension());
        assertEquals(SIGNATURE, result.configSignature());
        assertEquals(1, tenantChecks);
        assertEquals(1, approvals);
        assertEquals(0, policyReads);
    }

    @Test
    void modelCallStillRequiresCurrentSelectionRevisionAndSignature() {
        rejected(
                ErrorCode.RESOURCE_UNAVAILABLE,
                () -> service.requireProfile(worker, TARGET, 7, SIGNATURE, "DOCUMENT_EMBEDDING"));
        selected = TARGET.value();
        assertEquals(
                TARGET,
                service.requireProfile(worker, TARGET, 7, SIGNATURE, "QUERY_EMBEDDING")
                        .profileId());
        rejected(
                ErrorCode.VERSION_CONFLICT,
                () -> service.requireProfile(worker, TARGET, 6, SIGNATURE, "DOCUMENT_EMBEDDING"));
        rejected(
                ErrorCode.VERSION_CONFLICT,
                () ->
                        service.requireProfile(
                                worker, TARGET, 7, "b".repeat(64), "DOCUMENT_EMBEDDING"));
        assertEquals(2, policyReads);
    }

    @Test
    void nullIdIsValidationErrorBeforeRepositoryOrCatalog() {
        rejected(ErrorCode.VALIDATION_ERROR, () -> service.requireEmbeddingProfile(worker, null));
        assertEquals(1, tenantChecks);
        assertEquals(0, approvals);
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "inactive", "chat", "rerank"})
    void rejectsUnavailableOrNonEmbeddingTargets(String variant) {
        profile =
                switch (variant) {
                    case "missing" -> null;
                    case "inactive" -> profile("EMBEDDING", "DISABLED", 8000, null, 1536);
                    case "chat" -> profile("CHAT", "ACTIVE", 8000, 1000, null);
                    default -> profile("RERANK", "ACTIVE", 8000, null, null);
                };
        rejected(
                ErrorCode.RESOURCE_UNAVAILABLE,
                () -> service.requireEmbeddingProfile(worker, TARGET));
        assertEquals(0, approvals);
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "signature", "type", "dimension"})
    void rejectsMissingOrMismatchedControlledApproval(String variant) {
        approval =
                switch (variant) {
                    case "missing" -> null;
                    case "signature" -> approval("b".repeat(64), "EMBEDDING", 1536);
                    case "type" -> approval(SIGNATURE, "CHAT", 1536);
                    default -> approval(SIGNATURE, "EMBEDDING", 3072);
                };
        rejected(ErrorCode.FEATURE_DISABLED, () -> service.requireEmbeddingProfile(worker, TARGET));
    }

    @ParameterizedTest
    @ValueSource(strings = {"input", "output", "dimension", "zeroDimension"})
    void rejectsMalformedEmbeddingShapeEvenWhenApproved(String variant) {
        Integer dimension =
                "dimension".equals(variant) ? null : "zeroDimension".equals(variant) ? 0 : 1536;
        profile =
                profile(
                        "EMBEDDING",
                        "ACTIVE",
                        "input".equals(variant) ? 0 : 8000,
                        "output".equals(variant) ? 1000 : null,
                        dimension);
        approval = approval(SIGNATURE, "EMBEDDING", dimension);
        rejected(ErrorCode.FEATURE_DISABLED, () -> service.requireEmbeddingProfile(worker, TARGET));
    }

    private static ControlledProfile profile(
            String type, String status, int input, Integer output, Integer dimension) {
        return new ControlledProfile(
                TARGET.value(),
                "target",
                type,
                "fixture",
                "fixture",
                7,
                input,
                output,
                dimension,
                SIGNATURE,
                status);
    }

    private static ApprovedModelCatalog.Approval approval(
            String signature, String type, Integer dimension) {
        return new ApprovedModelCatalog.Approval(
                signature, type, dimension, "USD", BigDecimal.ZERO, BigDecimal.ZERO, "fixture-v1");
    }

    private static void rejected(ErrorCode code, Runnable operation) {
        assertEquals(code, assertThrows(BusinessException.class, operation::run).code());
    }
}
