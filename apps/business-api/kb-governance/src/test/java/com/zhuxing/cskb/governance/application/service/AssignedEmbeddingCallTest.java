package com.zhuxing.cskb.governance.application.service;

import static org.junit.jupiter.api.Assertions.*;

import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.governance.api.ModelCallService;
import com.zhuxing.cskb.governance.application.gateway.ApprovedModelCatalog;
import com.zhuxing.cskb.governance.application.gateway.GovernanceAccess;
import com.zhuxing.cskb.governance.application.gateway.ModelCallOwnership;
import com.zhuxing.cskb.governance.domain.model.CallReservation;
import com.zhuxing.cskb.governance.domain.model.ControlledProfile;
import com.zhuxing.cskb.governance.domain.model.QuotaAccount;
import com.zhuxing.cskb.governance.domain.model.TenantModelPolicy;
import com.zhuxing.cskb.governance.domain.policy.ModelCostPolicy;
import com.zhuxing.cskb.governance.domain.repository.ModelLedgerRepository;
import com.zhuxing.cskb.governance.domain.repository.ModelPolicyRepository;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AssignedEmbeddingCallTest {
    private static final ResourceId TARGET = new ResourceId("2102");
    private static final ResourceId JOB = new ResourceId("5002");
    private static final ResourceId MEMBER = new ResourceId("1301");
    private static final String SIGNATURE = "a".repeat(64);
    private static final String CALL_ID = "assigned-embedding-0001";
    private static final Instant NOW = Instant.parse("2026-12-07T23:59:00Z");
    private final TenantContext worker = new TenantContext(new ResourceId("1000"), null);
    private final List<TenantContext> assignmentContexts = new ArrayList<>();
    private final List<Integer> assignmentRevisions = new ArrayList<>();
    private final List<String> assignmentSignatures = new ArrayList<>();
    private ControlledProfile profile;
    private boolean approved;
    private boolean assigned;
    private String selected;
    private int policyReads;
    private int quotaWrites;
    private int dispatchWrites;
    private CallReservation call;
    private ModelLedgerRepository ledger;
    private ModelGovernanceApplicationService models;
    private ApprovedModelCatalog catalog;
    private GovernanceAccess access;
    private ModelCallApplicationService service;

    @BeforeEach
    void setup() {
        profile = profile(SIGNATURE, 8000);
        approved = true;
        assigned = true;
        selected = "2101";
        var policies =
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
                                            policyReads++;
                                            return new TenantModelPolicy(
                                                    "1000", "2100", null, selected, 1);
                                        default:
                                            throw new AssertionError(method.getName());
                                    }
                                });
        ledger =
                (ModelLedgerRepository)
                        Proxy.newProxyInstance(
                                getClass().getClassLoader(),
                                new Class<?>[] {ModelLedgerRepository.class},
                                (proxy, method, args) -> {
                                    switch (method.getName()) {
                                        case "findCall":
                                            return call;
                                        case "lockCurrentQuotas":
                                            assertEquals("1000", args[0]);
                                            assertEquals(MEMBER.value(), args[1]);
                                            return List.of(
                                                    quota("11", "TENANT"), quota("12", "MEMBER"));
                                        case "reserveQuota":
                                            quotaWrites++;
                                            return null;
                                        case "insertCall":
                                            call = (CallReservation) args[0];
                                            return null;
                                        case "dispatch":
                                            assertSame(call, args[0]);
                                            dispatchWrites++;
                                            return true;
                                        default:
                                            throw new AssertionError(method.getName());
                                    }
                                });
        access =
                new GovernanceAccess() {
                    public void requireTenant(TenantContext context) {
                        assertEquals(worker.tenantId(), context.tenantId());
                    }

                    public void requirePermission(TenantContext context, String permission) {
                        throw new AssertionError(
                                "Service admission does not require administration");
                    }
                };
        catalog =
                (tenant, id, revision) -> {
                    assertEquals(worker.tenantId(), tenant);
                    assertEquals(TARGET, id);
                    assertEquals(7, revision);
                    return approved
                            ? new ApprovedModelCatalog.Approval(
                                    profile.configSignature(),
                                    "EMBEDDING",
                                    1536,
                                    "USD",
                                    new BigDecimal("2"),
                                    BigDecimal.ZERO,
                                    "fixture-v1")
                            : null;
                };
        models =
                new ModelGovernanceApplicationService(
                        policies,
                        access,
                        catalog,
                        (context, action, type, id) -> {
                            throw new AssertionError();
                        });
        service =
                service(
                        new ModelCallOwnership() {
                            public ResourceId requireOwner(
                                    TenantContext context, ResourceId turnId, ResourceId jobId) {
                                return MEMBER;
                            }

                            public boolean assignedEmbeddingProfile(
                                    TenantContext context,
                                    ResourceId turnId,
                                    ResourceId jobId,
                                    ResourceId profileId,
                                    int revision,
                                    String signature) {
                                assignmentContexts.add(context);
                                assignmentRevisions.add(revision);
                                assignmentSignatures.add(signature);
                                assertNull(turnId);
                                assertEquals(JOB, jobId);
                                assertEquals(TARGET, profileId);
                                assertNotNull(signature);
                                return assigned;
                            }
                        });
    }

    @Test
    void approvedAssignedTargetReservesAndDispatchesWithOriginalBilledMember() {
        assertEquals(
                "RESERVED",
                service.reserve(
                                worker,
                                request("DOCUMENT_EMBEDDING", null, JOB, SIGNATURE, 3000, 0))
                        .reservationState());
        assertEquals(MEMBER.value(), call.memberId());
        assertEquals(JOB.value(), call.jobId());
        assertEquals(TARGET.value(), call.modelProfileId());
        assertTrue(dispatch().dispatchAllowed());
        assertEquals(2, assignmentContexts.size());
        assertEquals(MEMBER, assignmentContexts.getFirst().memberId());
        assertNull(assignmentContexts.getLast().memberId());
        assertEquals(List.of(7, 7), assignmentRevisions);
        assertEquals(List.of(SIGNATURE, SIGNATURE), assignmentSignatures);
        assertEquals(0, policyReads);
        assertEquals(2, quotaWrites);
        assertEquals(1, dispatchWrites);
    }

    @Test
    void defaultOwnershipDoesNotAllowUnassignedTarget() {
        service = service((context, turn, job) -> MEMBER);
        rejected(
                ErrorCode.RESOURCE_UNAVAILABLE,
                () ->
                        service.reserve(
                                worker,
                                request("DOCUMENT_EMBEDDING", null, JOB, SIGNATURE, 3000, 0)));
        assertNull(call);
        assertEquals(0, quotaWrites);
        assertEquals(1, policyReads);
    }

    @Test
    void defaultOwnershipStillPermitsCurrentEmbeddingThroughOriginalSelection() {
        selected = TARGET.value();
        service = service((context, turn, job) -> MEMBER);
        service.reserve(worker, request("DOCUMENT_EMBEDDING", null, JOB, SIGNATURE, 3000, 0));
        assertTrue(dispatch().dispatchAllowed());
        assertEquals(2, policyReads);
        assertTrue(assignmentContexts.isEmpty());
    }

    @Test
    void wrongSignatureRejectsBeforeReservationWritesEvenIfAssignmentAdapterReturnsTrue() {
        rejected(
                ErrorCode.VERSION_CONFLICT,
                () ->
                        service.reserve(
                                worker,
                                request("DOCUMENT_EMBEDDING", null, JOB, "b".repeat(64), 3000, 0)));
        assertNull(call);
        assertEquals(0, quotaWrites);
    }

    @Test
    void wrongRevisionRejectsBeforeReservationWritesEvenIfAssignmentAdapterReturnsTrue() {
        rejected(
                ErrorCode.VERSION_CONFLICT,
                () ->
                        service.reserve(
                                worker,
                                new ModelCallService.Reserve(
                                        CALL_ID,
                                        null,
                                        JOB,
                                        "DOCUMENT_EMBEDDING",
                                        TARGET,
                                        6,
                                        SIGNATURE,
                                        3000,
                                        0)));
        assertEquals(List.of(6), assignmentRevisions);
        assertNull(call);
        assertEquals(0, quotaWrites);
    }

    @Test
    void assignedTargetStillRequiresDeploymentApprovalBeforeReservationWrites() {
        approved = false;
        rejected(
                ErrorCode.FEATURE_DISABLED,
                () ->
                        service.reserve(
                                worker,
                                request("DOCUMENT_EMBEDDING", null, JOB, SIGNATURE, 3000, 0)));
        assertNull(call);
        assertEquals(0, quotaWrites);
    }

    @Test
    void revokedAssignmentRejectsFirstDispatchWithoutGrant() {
        reserve();
        assigned = false;
        rejected(ErrorCode.RESOURCE_UNAVAILABLE, this::dispatch);
        assertEquals(2, assignmentContexts.size());
        assertEquals("RESERVED", call.state());
        assertEquals(0, dispatchWrites);
    }

    @Test
    void changedControlledSignatureRejectsFirstDispatchEvenWithAssignment() {
        reserve();
        profile = profile("b".repeat(64), 8000);
        rejected(ErrorCode.VERSION_CONFLICT, this::dispatch);
        assertEquals(2, assignmentContexts.size());
        assertEquals(0, dispatchWrites);
    }

    @Test
    void revokedApprovalRejectsFirstDispatchEvenWithAssignment() {
        reserve();
        approved = false;
        rejected(ErrorCode.FEATURE_DISABLED, this::dispatch);
        assertEquals(0, dispatchWrites);
    }

    @Test
    void wrongDispatchSignatureRejectsBeforeAssignmentCheckOrGrant() {
        reserve();
        rejected(
                ErrorCode.VERSION_CONFLICT,
                () ->
                        service.dispatch(
                                worker, CALL_ID, new ModelCallService.Dispatch(7, "b".repeat(64))));
        assertEquals(1, assignmentContexts.size());
        assertEquals(0, dispatchWrites);
    }

    @ParameterizedTest
    @ValueSource(strings = {"QUERY_EMBEDDING", "CHAT", "REWRITE", "RERANK"})
    void otherJobPurposesRetainOriginalModelValidation(String purpose) {
        assertThrows(
                BusinessException.class,
                () -> service.reserve(worker, request(purpose, null, JOB, SIGNATURE, 3000, 0)));
        assertTrue(assignmentContexts.isEmpty());
        assertEquals(0, quotaWrites);
    }

    @Test
    void turnEmbeddingCannotUseJobAssignmentException() {
        rejected(
                ErrorCode.RESOURCE_UNAVAILABLE,
                () ->
                        service.reserve(
                                worker,
                                request(
                                        "DOCUMENT_EMBEDDING",
                                        new ResourceId("5003"),
                                        null,
                                        SIGNATURE,
                                        3000,
                                        0)));
        assertTrue(assignmentContexts.isEmpty());
        assertEquals(0, quotaWrites);
    }

    @Test
    void bothOwnersRejectBeforeAssignmentOrBudget() {
        rejected(
                ErrorCode.VALIDATION_ERROR,
                () ->
                        service.reserve(
                                worker,
                                request(
                                        "DOCUMENT_EMBEDDING",
                                        new ResourceId("5003"),
                                        JOB,
                                        SIGNATURE,
                                        3000,
                                        0)));
        assertTrue(assignmentContexts.isEmpty());
        assertEquals(0, quotaWrites);
    }

    @ParameterizedTest
    @ValueSource(strings = {"input", "output"})
    void assignedTargetStillEnforcesReservationTokenBounds(String variant) {
        rejected(
                ErrorCode.VALIDATION_ERROR,
                () ->
                        service.reserve(
                                worker,
                                request(
                                        "DOCUMENT_EMBEDDING",
                                        null,
                                        JOB,
                                        SIGNATURE,
                                        "input".equals(variant) ? 8001 : 3000,
                                        "output".equals(variant) ? 1 : 0)));
        assertNull(call);
        assertEquals(0, quotaWrites);
    }

    @Test
    void firstDispatchRechecksSavedInputAgainstControlledProfileLimit() {
        reserve();
        profile = profile(SIGNATURE, 2000);
        rejected(ErrorCode.VALIDATION_ERROR, this::dispatch);
        assertEquals(2, assignmentContexts.size());
        assertEquals(0, dispatchWrites);
    }

    private ModelCallApplicationService service(ModelCallOwnership ownership) {
        var ids = new AtomicLong(90000);
        return new ModelCallApplicationService(
                ledger,
                models,
                catalog,
                access,
                new ModelCostPolicy(),
                () -> new ResourceId(Long.toString(ids.incrementAndGet())),
                Clock.fixed(NOW, ZoneOffset.UTC),
                ownership);
    }

    private void reserve() {
        service.reserve(worker, request("DOCUMENT_EMBEDDING", null, JOB, SIGNATURE, 3000, 0));
    }

    private ModelCallService.DispatchResult dispatch() {
        return service.dispatch(worker, CALL_ID, new ModelCallService.Dispatch(7, SIGNATURE));
    }

    private static ModelCallService.Reserve request(
            String purpose,
            ResourceId turnId,
            ResourceId jobId,
            String signature,
            long input,
            int output) {
        return new ModelCallService.Reserve(
                CALL_ID, turnId, jobId, purpose, TARGET, 7, signature, input, output);
    }

    private static ControlledProfile profile(String signature, int maxInput) {
        return new ControlledProfile(
                TARGET.value(),
                "target",
                "EMBEDDING",
                "fixture",
                "fixture",
                7,
                maxInput,
                null,
                1536,
                signature,
                "ACTIVE");
    }

    private static QuotaAccount quota(String id, String scope) {
        return new QuotaAccount(
                id,
                scope,
                "TENANT".equals(scope) ? "1000" : MEMBER.value(),
                NOW.minusSeconds(86400),
                NOW.plusSeconds(86400),
                100,
                100000,
                new BigDecimal("100"),
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                0,
                0,
                0,
                0,
                10,
                "USD",
                true,
                0);
    }

    private static void rejected(ErrorCode code, Runnable operation) {
        assertEquals(code, assertThrows(BusinessException.class, operation::run).code());
    }
}
