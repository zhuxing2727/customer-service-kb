package com.zhuxing.cskb.governance.application.service;

import static org.junit.jupiter.api.Assertions.*;

import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.error.*;
import com.zhuxing.cskb.common.id.*;
import com.zhuxing.cskb.governance.api.*;
import com.zhuxing.cskb.governance.application.gateway.*;
import com.zhuxing.cskb.governance.domain.model.*;
import com.zhuxing.cskb.governance.domain.policy.ModelCostPolicy;
import com.zhuxing.cskb.governance.domain.repository.ModelLedgerRepository;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.*;

class ModelCallOrchestrationTest {
    private static final String SIGNATURE = "a".repeat(64);
    private final TenantContext tenant =
            new TenantContext(new ResourceId("1000"), new ResourceId("1301"));
    private final List<String> settledQuotaIds = new ArrayList<>();
    private final List<String> releasedQuotaIds = new ArrayList<>();
    private CallReservation call;
    private UsageRecord usage;
    private int conflictCount;
    private boolean ownerActive = true;
    private ResourceId liveMember = new ResourceId("1301");
    private Instant now = Instant.parse("2026-12-07T23:59:00Z");
    private ModelCallApplicationService service;

    @BeforeEach
    void setup() {
        var ids = new AtomicLong(90000);
        Clock clock =
                new Clock() {
                    public ZoneId getZone() {
                        return ZoneOffset.UTC;
                    }

                    public Clock withZone(ZoneId zone) {
                        return this;
                    }

                    public Instant instant() {
                        return now;
                    }
                };
        var repository =
                (ModelLedgerRepository)
                        Proxy.newProxyInstance(
                                getClass().getClassLoader(),
                                new Class<?>[] {ModelLedgerRepository.class},
                                (proxy, method, args) ->
                                        switch (method.getName()) {
                                            case "findCall" -> call;
                                            case "lockCurrentQuotas" ->
                                                    List.of(
                                                            quota("11", "TENANT"),
                                                            quota("12", "MEMBER"));
                                            case "quota" ->
                                                    quota(
                                                            (String) args[0],
                                                            "11".equals(args[0])
                                                                    ? "TENANT"
                                                                    : "MEMBER");
                                            case "reserveQuota" -> null;
                                            case "insertCall" -> {
                                                call = (CallReservation) args[0];
                                                yield null;
                                            }
                                            case "dispatch" -> {
                                                change("IN_FLIGHT", null, null);
                                                yield true;
                                            }
                                            case "markUnknown" -> {
                                                change("UNKNOWN", null, null);
                                                yield null;
                                            }
                                            case "complete" -> {
                                                change(
                                                        (String) args[1],
                                                        (String) args[2],
                                                        (BigDecimal) args[3]);
                                                yield null;
                                            }
                                            case "usage" -> usage;
                                            case "saveUsage" -> {
                                                usage = (UsageRecord) args[0];
                                                yield null;
                                            }
                                            case "settleQuota" -> {
                                                settledQuotaIds.add((String) args[0]);
                                                yield null;
                                            }
                                            case "releaseQuota" -> {
                                                releasedQuotaIds.add((String) args[0]);
                                                yield null;
                                            }
                                            case "releaseCall" -> {
                                                change("EXPIRED_RELEASED", null, null);
                                                yield null;
                                            }
                                            case "recoveryCandidates" -> List.of(call.callId());
                                            case "flagConflict" -> {
                                                conflictCount++;
                                                yield null;
                                            }
                                            default -> throw new AssertionError(method.getName());
                                        });
        GovernanceAccess access =
                new GovernanceAccess() {
                    public void requireTenant(TenantContext context) {
                        assertEquals(tenant.tenantId(), context.tenantId());
                    }

                    public void requirePermission(TenantContext context, String permission) {
                        requireTenant(context);
                    }
                };
        ModelGovernance models =
                new ModelGovernance() {
                    public List<Profile> profiles(TenantContext context) {
                        throw new AssertionError();
                    }

                    public Policy policy(TenantContext context) {
                        throw new AssertionError();
                    }

                    public Policy updatePolicy(TenantContext context, PolicyUpdate update) {
                        throw new AssertionError();
                    }

                    public Profile requireEmbeddingProfile(TenantContext context, ResourceId id) {
                        throw new AssertionError();
                    }

                    public Profile requireProfile(
                            TenantContext context,
                            ResourceId id,
                            int revision,
                            String signature,
                            String purpose) {
                        return new Profile(
                                id, "fixture", "CHAT", "fixture", "fixture", 1, 8000, 1000, null,
                                SIGNATURE);
                    }
                };
        ApprovedModelCatalog catalog =
                (t, p, r) ->
                        new ApprovedModelCatalog.Approval(
                                SIGNATURE,
                                "CHAT",
                                null,
                                "USD",
                                new BigDecimal("2"),
                                new BigDecimal("8"),
                                "fixture-v1");
        service =
                new ModelCallApplicationService(
                        repository,
                        models,
                        catalog,
                        access,
                        new ModelCostPolicy(),
                        () -> new ResourceId(Long.toString(ids.incrementAndGet())),
                        clock,
                        (c, t, j) -> {
                            if (!ownerActive) {
                                throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
                            }
                            return liveMember;
                        });
    }

    private void reserve() {
        service.reserve(
                tenant,
                new ModelCallService.Reserve(
                        "call-fixture-0001",
                        new ResourceId("5001"),
                        null,
                        "CHAT",
                        new ResourceId("3001"),
                        1,
                        SIGNATURE,
                        3000,
                        1000));
    }

    private ModelCallService.Settle actual(String hash) {
        return new ModelCallService.Settle(hash, "provider-1", "ACTUAL", 3000L, 200L, 1, SIGNATURE);
    }

    @Test
    void dispatchGrantCannotBeReplayedAfterLostResponse() {
        reserve();
        var request = new ModelCallService.Dispatch(1, SIGNATURE);
        assertTrue(service.dispatch(tenant, call.callId(), request).dispatchAllowed());
        assertFalse(service.dispatch(tenant, call.callId(), request).dispatchAllowed());
        assertFalse(service.status(tenant, call.callId()).dispatchAllowed());
    }

    @Test
    void settlementAfterMidnightUsesOriginalQuotaRowsAndDuplicateIsReadOnly() {
        reserve();
        service.dispatch(tenant, call.callId(), new ModelCallService.Dispatch(1, SIGNATURE));
        now = Instant.parse("2026-12-08T00:01:00Z");
        var first = service.settle(tenant, call.callId(), actual("b".repeat(64)));
        assertEquals("0.00760000", first.cost());
        assertEquals(List.of("11", "12"), settledQuotaIds);
        assertEquals(first, service.settle(tenant, call.callId(), actual("b".repeat(64))));
        assertEquals(2, settledQuotaIds.size());
        service.settle(tenant, call.callId(), actual("c".repeat(64)));
        assertEquals(1, conflictCount);
        assertEquals(2, settledQuotaIds.size());
    }

    @Test
    void unknownRetainsBudgetAndCanBeSettledWhenMeasuredUsageArrives() {
        reserve();
        service.dispatch(tenant, call.callId(), new ModelCallService.Dispatch(1, SIGNATURE));
        var unknown =
                new ModelCallService.Settle(
                        "b".repeat(64), "provider-1", "UNKNOWN", null, null, 1, SIGNATURE);
        assertEquals("UNKNOWN", service.settle(tenant, call.callId(), unknown).reservationState());
        now = now.plus(Duration.ofDays(1));
        service.recoverExpired(tenant, 10);
        assertTrue(settledQuotaIds.isEmpty());
        assertTrue(releasedQuotaIds.isEmpty());
        assertFalse(service.releaseUndispatched(tenant, call.callId()));
        assertEquals(
                "SETTLED",
                service.settle(tenant, call.callId(), actual("c".repeat(64))).reservationState());
    }

    @Test
    void onlyNeverDispatchedReservationsAreReleased() {
        reserve();
        assertTrue(service.releaseUndispatched(tenant, call.callId()));
        assertEquals(List.of("11", "12"), releasedQuotaIds);
        assertFalse(service.releaseUndispatched(tenant, call.callId()));
    }

    @Test
    void signatureAndOwnerMismatchRejectBeforeSideEffects() {
        reserve();
        assertThrows(
                BusinessException.class,
                () ->
                        service.dispatch(
                                tenant,
                                call.callId(),
                                new ModelCallService.Dispatch(2, SIGNATURE)));
        assertThrows(
                BusinessException.class,
                () -> service.requireOwner(tenant, call.callId(), new ResourceId("9999"), null));
        assertEquals("RESERVED", call.state());
    }

    @Test
    void measuredOverageRemainsUnknownWithoutPartiallySettlingEitherQuota() {
        reserve();
        service.dispatch(tenant, call.callId(), new ModelCallService.Dispatch(1, SIGNATURE));
        var overage =
                new ModelCallService.Settle(
                        "d".repeat(64), "provider-1", "ACTUAL", 1000000L, 1000L, 1, SIGNATURE);
        assertEquals("UNKNOWN", service.settle(tenant, call.callId(), overage).reservationState());
        assertTrue(settledQuotaIds.isEmpty());
        assertTrue(releasedQuotaIds.isEmpty());
        assertEquals(1000000L, usage.inputTokens());
        assertNull(usage.cost());
    }

    @Test
    void expiredExecutionStillAllowsWorkerRecoveryAndLateAccountingForOriginalMember() {
        var worker = new TenantContext(tenant.tenantId(), null);
        service.reserve(
                worker,
                new ModelCallService.Reserve(
                        "call-worker-0001",
                        null,
                        new ResourceId("5002"),
                        "CHAT",
                        new ResourceId("3001"),
                        1,
                        SIGNATURE,
                        3000,
                        1000));
        assertEquals("1301", call.memberId());
        service.dispatch(worker, call.callId(), new ModelCallService.Dispatch(1, SIGNATURE));
        ownerActive = false;
        now = now.plus(Duration.ofDays(1));
        assertEquals(1, service.recoverExpired(worker, 10));
        assertEquals("UNKNOWN", call.state());
        assertEquals("1301", usage.memberId());
        assertNull(usage.cost());
        assertTrue(settledQuotaIds.isEmpty());
        assertTrue(releasedQuotaIds.isEmpty());
        service.requireOwner(worker, call.callId(), null, new ResourceId("5002"));
        var first = service.settle(worker, call.callId(), actual("b".repeat(64)));
        assertEquals("0.00760000", first.cost());
        assertEquals("1301", usage.memberId());
        assertEquals(List.of("11", "12"), settledQuotaIds);
        assertEquals(first, service.settle(worker, call.callId(), actual("b".repeat(64))));
        assertEquals(2, settledQuotaIds.size());
    }

    @Test
    void liveOwnerChangePreventsFirstDispatchAndWrongMemberCannotBindStoredOwner() {
        reserve();
        liveMember = new ResourceId("1302");
        var worker = new TenantContext(tenant.tenantId(), null);
        assertThrows(
                BusinessException.class,
                () ->
                        service.dispatch(
                                worker,
                                call.callId(),
                                new ModelCallService.Dispatch(1, SIGNATURE)));
        assertEquals("RESERVED", call.state());
        assertThrows(
                BusinessException.class,
                () ->
                        service.requireOwner(
                                new TenantContext(tenant.tenantId(), liveMember),
                                call.callId(),
                                new ResourceId("5001"),
                                null));
    }

    private QuotaAccount quota(String id, String scope) {
        return new QuotaAccount(
                id,
                scope,
                "TENANT".equals(scope) ? "1000" : "1301",
                Instant.parse("2026-12-07T00:00:00Z"),
                Instant.parse("2026-12-08T00:00:00Z"),
                100,
                100000,
                new BigDecimal("100"),
                call == null ? BigDecimal.ZERO : call.reservedCost(),
                BigDecimal.ZERO,
                call == null ? 0 : call.reservedTokens(),
                0,
                call == null ? 0 : 1,
                0,
                10,
                "USD",
                true,
                0);
    }

    private void change(String state, String hash, BigDecimal cost) {
        var c = call;
        call =
                new CallReservation(
                        c.id(),
                        c.callId(),
                        c.memberId(),
                        c.turnId(),
                        c.jobId(),
                        c.modelProfileId(),
                        c.profileRevision(),
                        c.purpose(),
                        state,
                        c.allocations(),
                        c.reservedTokens(),
                        c.reservedCost(),
                        cost,
                        c.currency(),
                        c.maxOutputTokens(),
                        "provider-1",
                        "IN_FLIGHT".equals(state) ? now : c.dispatchStartedAt(),
                        now,
                        "UNKNOWN".equals(state) ? now.plusSeconds(300) : null,
                        c.reservationExpiresAt(),
                        hash,
                        c.price(),
                        1,
                        c.rowVersion() + 1);
    }
}
