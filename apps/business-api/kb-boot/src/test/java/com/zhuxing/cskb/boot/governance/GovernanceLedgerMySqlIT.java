package com.zhuxing.cskb.boot.governance;

import static org.junit.jupiter.api.Assertions.*;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.common.context.*;
import com.zhuxing.cskb.common.error.*;
import com.zhuxing.cskb.common.id.*;
import com.zhuxing.cskb.governance.api.*;
import com.zhuxing.cskb.governance.application.gateway.*;
import com.zhuxing.cskb.governance.application.service.*;
import com.zhuxing.cskb.governance.domain.model.LeaseSlot;
import com.zhuxing.cskb.governance.domain.policy.ModelCostPolicy;
import com.zhuxing.cskb.governance.infrastructure.persistence.mapper.*;
import com.zhuxing.cskb.governance.infrastructure.persistence.repository.*;
import com.zhuxing.cskb.platform.infrastructure.context.ExecutionContexts;
import com.zhuxing.cskb.platform.infrastructure.logging.Correlation;
import com.zhuxing.cskb.platform.infrastructure.tenant.TenantSqlPlugins;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Explicitly selected suite: real MySQL, real MP SQL and Spring transaction advice, no paid models.
 */
class GovernanceLedgerMySqlIT {
    private static final String SIGNATURE = "a".repeat(64);
    private static final AtomicLong IDS = new AtomicLong(980000000);
    private static DataSource source;
    private static SqlSessionTemplate sql;
    private static DataSourceTransactionManager manager;
    private JdbcTemplate jdbc;
    private MybatisModelLedgerRepository ledger;
    private MybatisConcurrencyRepository slots;
    private ModelCallService calls;
    private String profileId;
    private String sessionId;
    private String turnId;
    private String tenantQuotaId;
    private String memberQuotaId;
    private String callId;
    private Instant now;
    private Clock clock;
    private boolean ownerActive;
    private final List<String> fixtureIds = new ArrayList<>();

    private static String next() {
        return Long.toString(IDS.incrementAndGet());
    }

    @BeforeAll
    static void factory() throws Exception {
        String url = System.getenv("CSKB_BACKEND_JDBC_URL");
        String password = System.getenv("CSKB_BACKEND_JDBC_PASSWORD");
        if (url == null || password == null) {
            throw new IllegalStateException("REAL_MYSQL_CONFIGURATION_REQUIRED");
        }
        var ds = new DriverManagerDataSource(url, "cskb_java", password);
        source = ds;
        manager = new DataSourceTransactionManager(source);
        var config = new MybatisConfiguration();
        config.setMapUnderscoreToCamelCase(true);
        config.setLocalCacheScope(org.apache.ibatis.session.LocalCacheScope.STATEMENT);
        config.setLogImpl(org.apache.ibatis.logging.nologging.NoLoggingImpl.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(config);
        factory.setPlugins(TenantSqlPlugins.create());
        factory.setMapperLocations(
                new PathMatchingResourcePatternResolver()
                        .getResources("classpath*:mapper/governance/*.xml"));
        sql = new SqlSessionTemplate(Objects.requireNonNull(factory.getObject()));
    }

    @BeforeEach
    void setup() {
        jdbc = new JdbcTemplate(source);
        ownerActive = true;
        profileId = next();
        sessionId = next();
        turnId = next();
        tenantQuotaId = next();
        memberQuotaId = next();
        callId = "governance-it-" + next();
        fixtureIds.addAll(List.of(profileId, sessionId, turnId, tenantQuotaId, memberQuotaId));
        now = Instant.parse("2026-12-07T23:59:00Z");
        clock =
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
        jdbc.update(
                "INSERT INTO"
                    + " model_profiles(id,tenant_id,name,model_type,provider_code,model_name,endpoint_ref,secret_ref,max_input_tokens,max_output_tokens,parameters_json,data_policy_label,status,profile_revision,config_signature)"
                    + " VALUES"
                    + " (?,1000,'governance-fixture','CHAT','fixture','fixture','controlled-fixture','controlled-fixture',8000,1000,JSON_OBJECT('schemaVersion',1),'synthetic','ACTIVE',1,?)",
                profileId,
                SIGNATURE);
        jdbc.update(
                "INSERT INTO"
                    + " chat_sessions(id,tenant_id,owner_member_id,title,kb_scope_json,status,last_active_at)"
                    + " VALUES (?,1000,1301,'governance"
                    + " fixture',JSON_OBJECT('schemaVersion',1,'kbIds',JSON_ARRAY('1400')),'ACTIVE',UTC_TIMESTAMP(3))",
                sessionId);
        jdbc.update(
                "INSERT INTO"
                    + " chat_turns(id,tenant_id,session_id,turn_no,requested_by,idempotency_key,request_hash,status,retrieval_generation,prompt_version,authz_epoch_snapshot,currency,source_visibility_status,trace_id)"
                    + " VALUES (?,1000,?,1,1301,?"
                    + " ,?,'CREATED','fixture','fixture',1,'USD','NORMAL','governance-it')",
                turnId,
                sessionId,
                callId,
                SIGNATURE);
        insertQuota(tenantQuotaId, "1000", "TENANT", "1000");
        insertQuota(memberQuotaId, "1000", "MEMBER", "1301");
        ledger =
                new MybatisModelLedgerRepository(
                        sql.getMapper(GovernanceCallMapper.class),
                        sql.getMapper(GovernanceQuotaMapper.class),
                        sql.getMapper(GovernanceUsageMapper.class));
        slots = new MybatisConcurrencyRepository(sql.getMapper(GovernanceConcurrencyMapper.class));
        GovernanceAccess access =
                new GovernanceAccess() {
                    public void requireTenant(TenantContext context) {
                        assertEquals(
                                context.tenantId(), ExecutionContexts.requireTenant().tenantId());
                    }

                    public void requirePermission(TenantContext context, String permission) {
                        requireTenant(context);
                    }
                };
        ModelGovernance models =
                new ModelGovernance() {
                    public List<Profile> profiles(TenantContext c) {
                        throw new AssertionError();
                    }

                    public Policy policy(TenantContext c) {
                        throw new AssertionError();
                    }

                    public Policy updatePolicy(TenantContext c, PolicyUpdate p) {
                        throw new AssertionError();
                    }

                    public Profile requireEmbeddingProfile(TenantContext c, ResourceId id) {
                        throw new AssertionError();
                    }

                    public Profile requireProfile(
                            TenantContext c,
                            ResourceId id,
                            int revision,
                            String signature,
                            String purpose) {
                        assertEquals(profileId, id.value());
                        assertEquals(SIGNATURE, signature);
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
        var target =
                new ModelCallApplicationService(
                        ledger,
                        models,
                        catalog,
                        access,
                        new ModelCostPolicy(),
                        () -> new ResourceId(next()),
                        clock,
                        (c, t, j) -> {
                            if (!ownerActive) {
                                throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
                            }
                            return new ResourceId("1301");
                        });
        var proxy = new ProxyFactory(target);
        proxy.addAdvice(
                new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        calls = (ModelCallService) proxy.getProxy();
    }

    private void insertQuota(String id, String tenant, String type, String scope) {
        insertQuota(id, tenant, type, scope, "2026-12-07 00:00:00", "2026-12-08 00:00:00");
    }

    private void insertQuota(
            String id, String tenant, String type, String scope, String from, String to) {
        // Historical period is deliberate; no wall-clock or seeded current quota overlap.
        jdbc.update(
                "INSERT INTO"
                    + " quota_policies(id,tenant_id,scope_type,scope_id,period_start,period_end,request_limit,token_limit,cost_limit,concurrency_limit,currency)"
                    + " VALUES (?,?,?,?,?,?,100,100000,100,10,'USD')",
                id,
                tenant,
                type,
                scope,
                from,
                to);
    }

    private ExecutionContexts.Scope context(String tenant, String member) {
        return ExecutionContexts.open(
                new ExecutionContext(
                        Correlation.create(
                                RequestContext.Origin.JOB, "governance-it-" + next(), null),
                        new TenantContext(
                                new ResourceId(tenant),
                                member == null ? null : new ResourceId(member))));
    }

    private ModelCallService.Reserve request() {
        return new ModelCallService.Reserve(
                callId,
                new ResourceId(turnId),
                null,
                "CHAT",
                new ResourceId(profileId),
                1,
                SIGNATURE,
                3000,
                1000);
    }

    private ModelCallService.Settle actual(String hash) {
        return new ModelCallService.Settle(
                hash, "fixture-provider", "ACTUAL", 3000L, 200L, 1, SIGNATURE);
    }

    @Test
    void reserveDispatchCrossDaySettleDuplicateAndDifferentUsageAreDurable() {
        try (var context = context("1000", null)) {
            var tenant = ExecutionContexts.requireTenant();
            calls.reserve(tenant, request());
            assertBilledMember();
            recordStage("reserved");
            assertEquals(
                    new BigDecimal("0.01400000"),
                    ledger.quota(tenantQuotaId, false).reservedCost());
            // Dispatch commits independently even when its caller subsequently rolls back.
            new TransactionTemplate(manager)
                    .executeWithoutResult(
                            status -> {
                                assertTrue(
                                        calls.dispatch(
                                                        tenant,
                                                        callId,
                                                        new ModelCallService.Dispatch(1, SIGNATURE))
                                                .dispatchAllowed());
                                status.setRollbackOnly();
                            });
            assertEquals("IN_FLIGHT", ledger.findCall(callId, false).state());
            recordStage("dispatched");
            assertFalse(
                    calls.dispatch(tenant, callId, new ModelCallService.Dispatch(1, SIGNATURE))
                            .dispatchAllowed());
            now = Instant.parse("2026-12-08T00:01:00Z");
            var newPeriod = nextPeriodQuotas();
            ownerActive = false;
            calls.requireOwner(tenant, callId, new ResourceId(turnId), null);
            // Usage, both counter updates and reservation finalization must roll back together.
            new TransactionTemplate(manager)
                    .executeWithoutResult(
                            status -> {
                                assertEquals(
                                        "0.00760000",
                                        calls.settle(tenant, callId, actual("b".repeat(64)))
                                                .cost());
                                status.setRollbackOnly();
                            });
            assertNull(ledger.usage(callId));
            assertEquals("IN_FLIGHT", ledger.findCall(callId, false).state());
            for (String id : List.of(tenantQuotaId, memberQuotaId)) {
                assertEquals(new BigDecimal("0.01400000"), ledger.quota(id, false).reservedCost());
                assertEquals(new BigDecimal("0.00000000"), ledger.quota(id, false).spentCost());
            }
            var first = calls.settle(tenant, callId, actual("b".repeat(64)));
            assertEquals("0.00760000", first.cost());
            recordStage("settled-cross-day");
            assertEquals(first, calls.settle(tenant, callId, actual("b".repeat(64))));
            recordStage("duplicate-usage");
            calls.settle(
                    tenant,
                    callId,
                    new ModelCallService.Settle(
                            "c".repeat(64),
                            "different-provider",
                            "ACTUAL",
                            3500L,
                            300L,
                            1,
                            SIGNATURE));
            assertTrue(calls.status(tenant, callId).reconciliationRequired());
            recordStage("disputed-usage");
            assertEquals(
                    3500L, ledger.findCall(callId, false).allocations().dispute().inputTokens());
            assertOriginalPeriodSettled();
            assertBilledMember();
            assertNewPeriodUntouched(newPeriod);
            assertEquals(
                    1,
                    jdbc.queryForObject(
                            "SELECT COUNT(*) FROM model_usage WHERE call_id=?",
                            Integer.class,
                            callId));
        }
    }

    @Test
    void unknownRetainsReservationUntilRealUsageAndNeverRefundsOnExpiry() {
        try (var context = context("1000", null)) {
            var tenant = ExecutionContexts.requireTenant();
            calls.reserve(tenant, request());
            calls.dispatch(tenant, callId, new ModelCallService.Dispatch(1, SIGNATURE));
            ownerActive = false;
            now = now.plus(Duration.ofDays(1));
            var newPeriod = nextPeriodQuotas();
            assertEquals(1, calls.recoverExpired(tenant, 100));
            assertEquals(0, calls.recoverExpired(tenant, 100));
            assertFalse(calls.releaseUndispatched(tenant, callId));
            assertEquals("UNKNOWN", calls.status(tenant, callId).reservationState());
            recordStage("unknown-after-expiry");
            assertNull(ledger.usage(callId).cost());
            assertBilledMember();
            calls.requireOwner(tenant, callId, new ResourceId(turnId), null);
            var unknown =
                    new ModelCallService.Settle(
                            "b".repeat(64),
                            "fixture-provider",
                            "UNKNOWN",
                            null,
                            null,
                            1,
                            SIGNATURE);
            assertEquals("UNKNOWN", calls.settle(tenant, callId, unknown).reservationState());
            assertEquals("UNKNOWN", calls.settle(tenant, callId, unknown).reservationState());
            recordStage("unknown-duplicate");
            for (String id : List.of(tenantQuotaId, memberQuotaId)) {
                var q = ledger.quota(id, false);
                assertEquals(new BigDecimal("0.01400000"), q.reservedCost());
                assertEquals(4000, q.reservedTokens());
                assertEquals(1, q.reservedRequests());
                assertEquals(new BigDecimal("0.00000000"), q.spentCost());
                assertEquals(0, q.spentRequests());
            }
            var measured = actual("c".repeat(64));
            var settled = calls.settle(tenant, callId, measured);
            assertEquals("SETTLED", settled.reservationState());
            assertEquals(settled, calls.settle(tenant, callId, measured));
            recordStage("unknown-reconciled");
            assertOriginalPeriodSettled();
            assertBilledMember();
            assertNewPeriodUntouched(newPeriod);
        }
    }

    private void recordStage(String stage) {
        String report = System.getenv("CSKB_BACKEND_REPORT_DIR");
        if (report == null) return;
        var snapshot = new LinkedHashMap<String, Object>();
        snapshot.put("stage", stage);
        snapshot.put("clock", now.toString());
        snapshot.put("callId", callId);
        snapshot.put(
                "calls",
                jdbc.queryForList("SELECT * FROM model_call_reservations WHERE call_id=?", callId));
        snapshot.put(
                "usage", jdbc.queryForList("SELECT * FROM model_usage WHERE call_id=?", callId));
        snapshot.put(
                "quotas",
                jdbc.queryForList(
                        "SELECT * FROM quota_policies WHERE id IN (?,?)",
                        tenantQuotaId,
                        memberQuotaId));
        try {
            Path directory = Path.of(report, "h6-ledger");
            Files.createDirectories(directory);
            Files.writeString(
                    directory.resolve(callId + "-" + stage + ".json"),
                    new ObjectMapper()
                            .findAndRegisterModules()
                            .writerWithDefaultPrettyPrinter()
                            .writeValueAsString(snapshot));
        } catch (Exception failure) {
            throw new AssertionError("H6_LEDGER_EVIDENCE_WRITE_FAILED", failure);
        }
    }

    private List<String> nextPeriodQuotas() {
        var result = List.of(next(), next());
        fixtureIds.addAll(result);
        insertQuota(
                result.get(0),
                "1000",
                "TENANT",
                "1000",
                "2026-12-08 00:00:00",
                "2026-12-10 00:00:00");
        insertQuota(
                result.get(1),
                "1000",
                "MEMBER",
                "1301",
                "2026-12-08 00:00:00",
                "2026-12-10 00:00:00");
        return result;
    }

    private void assertBilledMember() {
        assertNull(ExecutionContexts.requireTenant().memberId());
        var call = ledger.findCall(callId, false);
        assertEquals("1301", call.memberId());
        assertEquals(tenantQuotaId, call.allocations().tenantQuotaId());
        assertEquals(memberQuotaId, call.allocations().memberQuotaId());
        var usage = ledger.usage(callId);
        if (usage != null) {
            assertEquals("1301", usage.memberId());
        }
    }

    private void assertOriginalPeriodSettled() {
        for (String id : List.of(tenantQuotaId, memberQuotaId)) {
            var quota = ledger.quota(id, false);
            assertEquals(new BigDecimal("0.00760000"), quota.spentCost());
            assertEquals(new BigDecimal("0.00000000"), quota.reservedCost());
            assertEquals(0, quota.reservedTokens());
            assertEquals(0, quota.reservedRequests());
            assertEquals(3200, quota.spentTokens());
            assertEquals(1, quota.spentRequests());
            assertEquals(Instant.parse("2026-12-07T00:00:00Z"), quota.periodStart());
        }
    }

    private void assertNewPeriodUntouched(List<String> ids) {
        for (String id : ids) {
            var quota = ledger.quota(id, false);
            assertEquals(new BigDecimal("0.00000000"), quota.spentCost());
            assertEquals(new BigDecimal("0.00000000"), quota.reservedCost());
            assertEquals(0, quota.spentTokens());
            assertEquals(0, quota.reservedTokens());
            assertEquals(0, quota.spentRequests());
            assertEquals(0, quota.reservedRequests());
        }
    }

    @Test
    void twentyOneParallelEnvironmentClaimsAcrossTwoTenantsAndExpiredForeignSlotReclaim()
            throws Exception {
        String environment = "environment:gov-it-" + next();
        environmentScope = environment;
        otherTurn();
        var begin = new CountDownLatch(1);
        var grants = new CopyOnWriteArrayList<LeaseSlot>();
        var denials = new CopyOnWriteArrayList<Throwable>();
        try (var pool = Executors.newFixedThreadPool(21)) {
            var futures = new ArrayList<Future<?>>();
            for (int i = 0; i < 21; i++) {
                String tenant = i % 2 == 0 ? "1000" : "2000";
                futures.add(
                        pool.submit(
                                () -> {
                                    try (var context = context(tenant, null)) {
                                        begin.await();
                                        var transaction = new TransactionTemplate(manager);
                                        transaction.setIsolationLevel(
                                                java.sql.Connection.TRANSACTION_READ_COMMITTED);
                                        LeaseSlot grant =
                                                retry(
                                                        () ->
                                                                transaction.execute(
                                                                        status -> {
                                                                            slots.lockEnvironment(
                                                                                    environment);
                                                                            if (slots.activeCount(
                                                                                            environment,
                                                                                            now)
                                                                                    >= 20) {
                                                                                throw new BusinessException(
                                                                                        ErrorCode
                                                                                                .SERVICE_BUSY);
                                                                            }
                                                                            for (int number = 1;
                                                                                    number <= 20;
                                                                                    number++) {
                                                                                var row =
                                                                                        new LeaseSlot(
                                                                                                next(),
                                                                                                tenant,
                                                                                                null,
                                                                                                null,
                                                                                                environment,
                                                                                                number,
                                                                                                "fixture",
                                                                                                UUID.randomUUID()
                                                                                                        .toString(),
                                                                                                now
                                                                                                        .plusSeconds(
                                                                                                                15),
                                                                                                now);
                                                                                // Lease table
                                                                                // requires an
                                                                                // owner. Both
                                                                                // tenant fixture
                                                                                // rows exist;
                                                                                // tenant 2000 gets
                                                                                // its own turn
                                                                                // below.
                                                                                row =
                                                                                        new LeaseSlot(
                                                                                                row
                                                                                                        .id(),
                                                                                                tenant,
                                                                                                tenant
                                                                                                                .equals(
                                                                                                                        "1000")
                                                                                                        ? turnId
                                                                                                        : otherTurn(),
                                                                                                null,
                                                                                                environment,
                                                                                                number,
                                                                                                row
                                                                                                        .ownerInstance(),
                                                                                                row
                                                                                                        .leaseToken(),
                                                                                                row
                                                                                                        .expiresAt(),
                                                                                                row
                                                                                                        .heartbeatAt());
                                                                                if (slots.claim(
                                                                                        row, now)) {
                                                                                    return row;
                                                                                }
                                                                            }
                                                                            throw new BusinessException(
                                                                                    ErrorCode
                                                                                            .SERVICE_BUSY);
                                                                        }));
                                        grants.add(grant);
                                    } catch (Throwable failure) {
                                        denials.add(failure);
                                    }
                                }));
            }
            begin.countDown();
            for (var future : futures) {
                future.get(60, TimeUnit.SECONDS);
            }
        }
        try {
            assertEquals(
                    20,
                    grants.size(),
                    "All successful transactions must share one global environment limit");
            assertEquals(1, denials.size());
            assertTrue(grants.stream().map(LeaseSlot::tenantId).distinct().count() > 1);
            LeaseSlot old =
                    grants.stream()
                            .filter(s -> "1000".equals(s.tenantId()))
                            .findFirst()
                            .orElseThrow();
            now = now.plusSeconds(16);
            try (var context = context("2000", null)) {
                new TransactionTemplate(manager)
                        .executeWithoutResult(
                                status -> {
                                    slots.lockEnvironment(environment);
                                    assertTrue(
                                            slots.claim(
                                                    new LeaseSlot(
                                                            next(),
                                                            "2000",
                                                            otherTurn(),
                                                            null,
                                                            environment,
                                                            old.slotNo(),
                                                            "replacement",
                                                            UUID.randomUUID().toString(),
                                                            now.plusSeconds(15),
                                                            now),
                                                    now));
                                });
            }
            try (var context = context("1000", null)) {
                assertEquals(0, slots.renew("1000", old.leaseToken(), now, now.plusSeconds(15)));
                assertEquals(0, slots.release("1000", old.leaseToken()));
            }
        } finally {
            jdbc.update("DELETE FROM concurrency_leases WHERE scope_key=?", environment);
        }
    }

    @Test
    void parallelReservationsCannotOverspendTenantOrMember() throws Exception {
        jdbc.update(
                "UPDATE quota_policies SET cost_limit=0.01400000 WHERE id IN (?,?)",
                tenantQuotaId,
                memberQuotaId);
        var begin = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(12)) {
            var futures = new ArrayList<Future<Boolean>>();
            for (int index = 0; index < 12; index++) {
                String contender = callId + "-" + index;
                futures.add(
                        pool.submit(
                                () -> {
                                    try (var context = context("1000", "1301")) {
                                        begin.await();
                                        try {
                                            retry(
                                                    () ->
                                                            calls.reserve(
                                                                    ExecutionContexts
                                                                            .requireTenant(),
                                                                    new ModelCallService.Reserve(
                                                                            contender,
                                                                            new ResourceId(turnId),
                                                                            null,
                                                                            "CHAT",
                                                                            new ResourceId(
                                                                                    profileId),
                                                                            1,
                                                                            SIGNATURE,
                                                                            3000,
                                                                            1000)));
                                            return true;
                                        } catch (BusinessException denied) {
                                            assertEquals(ErrorCode.QUOTA_EXCEEDED, denied.code());
                                            return false;
                                        }
                                    }
                                }));
            }
            begin.countDown();
            int success = 0;
            for (var future : futures) {
                if (future.get(60, TimeUnit.SECONDS)) {
                    success++;
                }
            }
            assertEquals(1, success);
        }
        try (var context = context("1000", "1301")) {
            for (String id : List.of(tenantQuotaId, memberQuotaId)) {
                assertEquals(new BigDecimal("0.01400000"), ledger.quota(id, false).reservedCost());
                assertEquals(1, ledger.quota(id, false).reservedRequests());
            }
        }
    }

    private static <T> T retry(java.util.function.Supplier<T> work) {
        for (int attempt = 0; ; attempt++) {
            try {
                return work.get();
            } catch (org.springframework.dao.TransientDataAccessException collision) {
                if (attempt >= 24) {
                    throw collision;
                }
            }
        }
    }

    private String environmentScope;
    private volatile String secondSession;
    private volatile String secondTurn;

    private synchronized String otherTurn() {
        if (secondTurn != null) {
            return secondTurn;
        }
        secondSession = next();
        secondTurn = next();
        jdbc.update(
                "INSERT INTO"
                    + " chat_sessions(id,tenant_id,owner_member_id,title,kb_scope_json,status,last_active_at)"
                    + " VALUES (?,2000,2301,'governance"
                    + " fixture',JSON_OBJECT('schemaVersion',1,'kbIds',JSON_ARRAY('2400')),'ACTIVE',UTC_TIMESTAMP(3))",
                secondSession);
        jdbc.update(
                "INSERT INTO"
                    + " chat_turns(id,tenant_id,session_id,turn_no,requested_by,idempotency_key,request_hash,status,retrieval_generation,prompt_version,authz_epoch_snapshot,currency,source_visibility_status,trace_id)"
                    + " VALUES"
                    + " (?,2000,?,1,2301,?,?,'CREATED','fixture','fixture',1,'USD','NORMAL','governance-it')",
                secondTurn,
                secondSession,
                callId,
                SIGNATURE);
        return secondTurn;
    }

    @AfterEach
    void cleanup() {
        ExecutionContexts.clear();
        if (environmentScope != null) {
            jdbc.update("DELETE FROM concurrency_leases WHERE scope_key=?", environmentScope);
        }
        jdbc.update("DELETE FROM model_usage WHERE call_id LIKE ?", callId + "%");
        jdbc.update("DELETE FROM model_call_reservations WHERE call_id LIKE ?", callId + "%");
        for (String id : fixtureIds) {
            jdbc.update("DELETE FROM quota_policies WHERE id=?", id);
        }
        if (secondTurn != null) {
            jdbc.update("DELETE FROM chat_turns WHERE id=?", secondTurn);
        }
        if (secondSession != null) {
            jdbc.update("DELETE FROM chat_sessions WHERE id=?", secondSession);
        }
        jdbc.update("DELETE FROM chat_turns WHERE id=?", turnId);
        jdbc.update("DELETE FROM chat_sessions WHERE id=?", sessionId);
        jdbc.update("DELETE FROM model_profiles WHERE id=?", profileId);
    }
}
