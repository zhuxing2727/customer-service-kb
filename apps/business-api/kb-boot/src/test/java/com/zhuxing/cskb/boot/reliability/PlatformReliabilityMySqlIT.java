package com.zhuxing.cskb.boot.reliability;

import static org.junit.jupiter.api.Assertions.*;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.common.context.*;
import com.zhuxing.cskb.common.error.*;
import com.zhuxing.cskb.common.id.*;
import com.zhuxing.cskb.platform.api.IdempotencyExecutor;
import com.zhuxing.cskb.platform.infrastructure.context.ExecutionContexts;
import com.zhuxing.cskb.platform.infrastructure.idempotency.ReplayPolicy;
import com.zhuxing.cskb.platform.infrastructure.logging.Correlation;
import com.zhuxing.cskb.platform.infrastructure.messaging.OutboxRelay;
import com.zhuxing.cskb.platform.infrastructure.persistence.mapper.*;
import com.zhuxing.cskb.platform.infrastructure.persistence.repository.*;
import com.zhuxing.cskb.platform.infrastructure.tenant.TenantSqlPlugins;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.session.LocalCacheScope;
import org.junit.jupiter.api.*;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Selected explicitly: missing real MySQL configuration is an error, never a skipped test. */
class PlatformReliabilityMySqlIT {
    private static MybatisIdempotencyExecutor idempotency;
    private static MybatisOutboxStore outbox;
    private static MybatisInboxStore inbox;
    private static OutboxMapper outboxMapper;
    private static DataSourceTransactionManager manager;
    private static JdbcTemplate jdbc;
    private static final AtomicLong ids = new AtomicLong(910000000);
    private static final ObjectMapper json = new ObjectMapper();

    @BeforeAll
    static void configure() throws Exception {
        String url = System.getenv("CSKB_BACKEND_JDBC_URL");
        String password = System.getenv("CSKB_BACKEND_JDBC_PASSWORD");
        if (url == null || password == null)
            throw new IllegalStateException("REAL_MYSQL_CONFIGURATION_REQUIRED");
        var source = new UnpooledDataSource("com.mysql.cj.jdbc.Driver", url, "cskb_java", password);
        source.setDefaultTransactionIsolationLevel(java.sql.Connection.TRANSACTION_READ_COMMITTED);
        jdbc = new JdbcTemplate(source);
        manager = new DataSourceTransactionManager(source);
        var config = new MybatisConfiguration();
        config.setLogImpl(org.apache.ibatis.logging.nologging.NoLoggingImpl.class);
        config.setLocalCacheScope(LocalCacheScope.STATEMENT);
        config.setMapUnderscoreToCamelCase(true);
        config.addInterceptor(TenantSqlPlugins.create());
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(config);
        factory.setMapperLocations(
                new PathMatchingResourcePatternResolver()
                        .getResources("classpath*:/mapper/platform/*.xml"));
        var sessions = new SqlSessionTemplate(factory.getObject());
        IdGenerator generator = () -> new ResourceId(Long.toString(ids.incrementAndGet()));
        idempotency =
                new MybatisIdempotencyExecutor(
                        sessions.getMapper(IdempotencyMapper.class),
                        generator,
                        manager,
                        json,
                        new ReplayPolicy());
        outboxMapper = sessions.getMapper(OutboxMapper.class);
        outbox = new MybatisOutboxStore(outboxMapper, generator, json, Clock.systemUTC());
        inbox =
                new MybatisInboxStore(
                        sessions.getMapper(InboxMapper.class), generator, json, manager);
    }

    private ExecutionContext context(String tenant, String member) {
        return new ExecutionContext(
                Correlation.create(
                        RequestContext.Origin.JOB, "reliability-" + ids.incrementAndGet(), null),
                new TenantContext(new ResourceId(tenant), new ResourceId(member)));
    }

    private IdempotencyExecutor.Result create(String tenant, String name) {
        String id = Long.toString(ids.incrementAndGet());
        jdbc.update(
                "INSERT INTO"
                    + " knowledge_bases(id,tenant_id,name,status,default_retrieval_profile_json)"
                    + " VALUES(?,?,?,'ACTIVE',JSON_OBJECT('schemaVersion',1))",
                id,
                tenant,
                name);
        return new IdempotencyExecutor.Result(
                "KB", new ResourceId(id), 201, "{\"schemaVersion\":1,\"kbId\":\"" + id + "\"}");
    }

    @AfterEach
    void clear() {
        ExecutionContexts.clear();
    }

    @Test
    void fiftyConcurrentIdenticalRequestsCreateOneDurableResource() throws Exception {
        var context = context("1000", "1301");
        String key = UUID.randomUUID().toString(), name = "idempotency-" + key;
        try (var pool = Executors.newFixedThreadPool(10)) {
            var futures = new ArrayList<Future<IdempotencyExecutor.Result>>();
            for (int i = 0; i < 50; i++)
                futures.add(
                        pool.submit(
                                () ->
                                        idempotency.execute(
                                                context,
                                                "fixture.create",
                                                key,
                                                Map.of("name", name),
                                                () -> create("1000", name))));
            var resources = new HashSet<ResourceId>();
            for (var future : futures) resources.add(future.get(30, TimeUnit.SECONDS).resourceId());
            assertEquals(1, resources.size());
        }
        assertEquals(
                1,
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM knowledge_bases WHERE tenant_id=1000 AND name=?",
                        Integer.class,
                        name));
        assertEquals(
                1,
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM api_idempotency_records WHERE tenant_id=1000 AND"
                                + " idempotency_key=? AND status='SUCCEEDED'",
                        Integer.class,
                        key));
    }

    @Test
    void failedBusinessWorkRollsBackBothMappingAndResource() {
        var context = context("1000", "1301");
        String key = UUID.randomUUID().toString();
        assertThrows(
                IllegalStateException.class,
                () ->
                        idempotency.execute(
                                context,
                                "fixture.failure",
                                key,
                                Map.of("name", key),
                                () -> {
                                    create("1000", key);
                                    throw new IllegalStateException("synthetic-crash");
                                }));
        assertEquals(
                0,
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM knowledge_bases WHERE name=?", Integer.class, key));
        assertEquals(
                0,
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM api_idempotency_records WHERE idempotency_key=?",
                        Integer.class,
                        key));
        assertNotNull(
                idempotency.execute(
                        context,
                        "fixture.failure",
                        key,
                        Map.of("name", key),
                        () -> create("1000", key)));
    }

    @Test
    void tenantActorAndOperationScopesDoNotShareResourcesAndH3StillFailsClosed() {
        String key = UUID.randomUUID().toString();
        var context = context("1000", "1301");
        var a =
                idempotency.execute(
                        context, "fixture.scope", key, Map.of("v", 1), () -> create("1000", key));
        var b =
                idempotency.execute(
                        context("2000", "2301"),
                        "fixture.scope",
                        key,
                        Map.of("v", 1),
                        () -> create("2000", key));
        var c =
                idempotency.execute(
                        context("1000", "1302"),
                        "fixture.scope",
                        key,
                        Map.of("v", 1),
                        () -> create("1000", key));
        var d =
                idempotency.execute(
                        context, "fixture.other", key, Map.of("v", 1), () -> create("1000", key));
        assertEquals(
                4, Set.of(a.resourceId(), b.resourceId(), c.resourceId(), d.resourceId()).size());
        assertTrue(
                Set.of(ErrorCode.FEATURE_DISABLED, ErrorCode.IDEMPOTENCY_CONFLICT)
                        .contains(
                                assertThrows(
                                                BusinessException.class,
                                                () ->
                                                        idempotency.execute(
                                                                context,
                                                                "fixture.scope",
                                                                key,
                                                                Map.of("v", 2),
                                                                () -> {
                                                                    fail(
                                                                            "mismatching request"
                                                                                + " must not"
                                                                                + " execute"
                                                                                + " business work");
                                                                    return null;
                                                                }))
                                        .code()));
    }

    @Test
    void inboxMutationIsAtomicAndDuplicatePayloadCannotRunAgain() throws Exception {
        var context = context("1000", "1301");
        var tx = new TransactionTemplate(manager);
        String eventId;
        try (var ignored = ExecutionContexts.open(context)) {
            eventId =
                    tx.execute(
                            status ->
                                    outbox.append(
                                            context,
                                            "document.ingest.failed.v1",
                                            "JOB",
                                            new ResourceId("1400"),
                                            Map.of(
                                                    "jobId",
                                                    "1400",
                                                    "attempt",
                                                    1,
                                                    "fencingToken",
                                                    1)));
        }
        String event =
                jdbc.queryForObject(
                        "SELECT payload_json FROM outbox_events WHERE event_id=?",
                        String.class,
                        eventId);
        String name = UUID.randomUUID().toString();
        assertThrows(
                IllegalStateException.class,
                () ->
                        inbox.consume(
                                context,
                                "fixture-consumer",
                                event,
                                () -> {
                                    create("1000", name);
                                    throw new IllegalStateException("before-commit");
                                }));
        assertEquals(
                0,
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM inbox_events WHERE event_id=?",
                        Integer.class,
                        eventId));
        assertTrue(inbox.consume(context, "fixture-consumer", event, () -> create("1000", name)));
        assertFalse(
                inbox.consume(
                        context, "fixture-consumer", event, () -> fail("duplicate delivery")));
        var changed = json.readTree(event);
        ((com.fasterxml.jackson.databind.node.ObjectNode) changed.path("payload"))
                .put("attempt", 2);
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        inbox.consume(
                                context,
                                "fixture-consumer",
                                changed.toString(),
                                () -> fail("poisoned event")));
        assertEquals(
                1,
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM knowledge_bases WHERE name=?", Integer.class, name));
    }

    @Test
    void relayNeverMarksSentBeforePublisherConfirmAndFencesLateOwner() {
        var context = context("2000", "2301");
        var tx = new TransactionTemplate(manager);
        String eventId;
        try (var ignored = ExecutionContexts.open(context)) {
            eventId =
                    tx.execute(
                            status ->
                                    outbox.append(
                                            context,
                                            "document.cleanup.v1",
                                            "DOCUMENT",
                                            new ResourceId("2400"),
                                            Map.of("deleteRequestId", "2400")));
        }
        var failing =
                new OutboxRelay(
                        outboxMapper,
                        manager,
                        (id, type, value) -> {
                            throw new java.io.IOException("confirm-lost");
                        });
        assertEquals(0, failing.run(context, 1));
        assertEquals(
                "PENDING",
                jdbc.queryForObject(
                        "SELECT status FROM outbox_events WHERE event_id=?",
                        String.class,
                        eventId));
        jdbc.update(
                "UPDATE outbox_events SET next_attempt_at=UTC_TIMESTAMP(3) WHERE event_id=?",
                eventId);
        var confirmed =
                new OutboxRelay(
                        outboxMapper, manager, (id, type, value) -> assertEquals(eventId, id));
        assertEquals(1, confirmed.run(context, 1));
        assertEquals(
                "SENT",
                jdbc.queryForObject(
                        "SELECT status FROM outbox_events WHERE event_id=?",
                        String.class,
                        eventId));
        try (var ignored = ExecutionContexts.open(context)) {
            int changed =
                    java.util.Objects.requireNonNull(
                            tx.execute(
                                    status ->
                                            outboxMapper.sent(
                                                    "2000",
                                                    jdbc.queryForObject(
                                                            "SELECT id FROM outbox_events WHERE"
                                                                    + " event_id=?",
                                                            String.class,
                                                            eventId),
                                                    "expired-owner")));
            assertEquals(0, changed);
        }
    }
}
