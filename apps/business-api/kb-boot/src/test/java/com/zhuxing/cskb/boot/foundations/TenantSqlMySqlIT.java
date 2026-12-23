package com.zhuxing.cskb.boot.foundations;

import static org.junit.jupiter.api.Assertions.*;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.zhuxing.cskb.boot.bootstrap.DatabaseConfiguration;
import com.zhuxing.cskb.boot.bootstrap.RuntimeConfiguration;
import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.context.RequestContext;
import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.common.pagination.CursorPosition;
import com.zhuxing.cskb.common.pagination.CursorScope;
import com.zhuxing.cskb.common.pagination.CursorWindow;
import com.zhuxing.cskb.platform.infrastructure.context.ExecutionContexts;
import com.zhuxing.cskb.platform.infrastructure.logging.Correlation;
import com.zhuxing.cskb.platform.infrastructure.pagination.HmacCursorCodec;
import com.zhuxing.cskb.platform.infrastructure.tenant.TenantSqlPlugins;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.apache.ibatis.annotations.*;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.*;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.*;

/** Real MySQL is mandatory for this explicitly selected integration test. */
class TenantSqlMySqlIT {
    private static SqlSessionFactory factory;

    interface BoundaryMapper {
        @Select("SELECT id,tenant_id,name FROM knowledge_bases ORDER BY id")
        List<Map<String, Object>> list();

        @Select("SELECT id,tenant_id,name FROM knowledge_bases WHERE id=#{id}")
        Map<String, Object> byId(String id);

        @Select(
                "SELECT k.id,k.tenant_id,m.member_id FROM knowledge_bases k JOIN kb_members m ON"
                        + " m.tenant_id=k.tenant_id AND m.kb_id=k.id ORDER BY m.member_id")
        List<Map<String, Object>> join();

        @Select(
                "SELECT k.id FROM knowledge_bases k WHERE EXISTS(SELECT 1 FROM kb_members m WHERE"
                        + " m.kb_id=k.id)")
        List<String> subquery();

        @Select(
                "SELECT id FROM knowledge_bases WHERE name='Synthetic knowledge base' UNION ALL"
                        + " SELECT id FROM knowledge_bases WHERE name='Synthetic knowledge base'")
        List<String> union();

        @Insert(
                "INSERT INTO knowledge_bases(id,name,status,default_retrieval_profile_json)"
                        + " VALUES(#{id},#{name},'ACTIVE',JSON_OBJECT('schemaVersion',1))")
        int insert(@Param("id") String id, @Param("name") String name);

        @Insert(
                "INSERT INTO"
                    + " knowledge_bases(id,tenant_id,name,status,default_retrieval_profile_json)"
                    + " VALUES(#{id},2000,'bad','ACTIVE',JSON_OBJECT('schemaVersion',1))")
        int explicitTenant(String id);

        @Update("UPDATE knowledge_bases SET tenant_id=2000 WHERE id=#{id}")
        int moveTenant(String id);

        @Update("UPDATE knowledge_bases SET name=#{name} WHERE id=#{id}")
        int rename(@Param("id") String id, @Param("name") String name);

        @Delete("DELETE FROM knowledge_bases WHERE id=#{id}")
        int delete(String id);

        @InterceptorIgnore(tenantLine = "true")
        @Select("SELECT id FROM knowledge_bases")
        List<String> bypass();

        @Select("SELECT login_name_normalized FROM users")
        List<String> globalUsers();

        @Update("CREATE TABLE should_never_exist(id BIGINT)")
        int ddl();

        @Select("SELECT id FROM knowledge_bases; SELECT id FROM knowledge_bases")
        List<String> multiple();

        @Select(
                "SELECT CAST(id AS CHAR) AS id,created_at AS createdAt FROM knowledge_bases WHERE"
                        + " name LIKE 'cursor-%' ORDER BY created_at DESC,id DESC LIMIT 1")
        PageRow upper();

        @Select(
                "SELECT CAST(id AS CHAR) AS id,created_at AS createdAt FROM knowledge_bases WHERE"
                    + " name LIKE 'cursor-%' AND (created_at>#{afterTime} OR"
                    + " (created_at=#{afterTime} AND id>#{afterId})) AND (created_at<#{upperTime}"
                    + " OR (created_at=#{upperTime} AND id<=#{upperId})) ORDER BY created_at,id"
                    + " LIMIT #{size}")
        List<PageRow> page(
                @Param("afterTime") LocalDateTime afterTime,
                @Param("afterId") String afterId,
                @Param("upperTime") LocalDateTime upperTime,
                @Param("upperId") String upperId,
                @Param("size") int size);
    }

    public record PageRow(String id, LocalDateTime createdAt) {}

    @BeforeAll
    static void createFactory() {
        String url = System.getenv("CSKB_T06_JDBC_URL"),
                password = System.getenv("CSKB_T06_JDBC_PASSWORD");
        if (url == null || password == null)
            throw new IllegalStateException("REAL_MYSQL_CONFIGURATION_REQUIRED");
        var source = new UnpooledDataSource("com.mysql.cj.jdbc.Driver", url, "cskb_java", password);
        source.setDefaultTransactionIsolationLevel(java.sql.Connection.TRANSACTION_READ_COMMITTED);
        var config = new MybatisConfiguration();
        config.setLogImpl(org.apache.ibatis.logging.nologging.NoLoggingImpl.class);
        config.setLocalCacheScope(LocalCacheScope.STATEMENT);
        config.setEnvironment(new Environment("real-mysql", new JdbcTransactionFactory(), source));
        config.addInterceptor(TenantSqlPlugins.create());
        config.addMapper(BoundaryMapper.class);
        factory = new MybatisSqlSessionFactoryBuilder().build(config);
    }

    private ExecutionContexts.Scope tenant(String id) {
        return ExecutionContexts.open(
                new ExecutionContext(
                        Correlation.create(RequestContext.Origin.JOB, "sql-" + id, null),
                        new TenantContext(
                                new ResourceId(id),
                                new ResourceId(id.equals("1000") ? "1301" : "2301"))));
    }

    @AfterEach
    void cleanup() {
        ExecutionContexts.clear();
    }

    @Test
    void handwrittenSelectJoinSubqueryAndUnionStayWithinTenant() {
        for (String id : List.of("1000", "2000")) {
            try (var context = tenant(id);
                    var session = factory.openSession(true)) {
                var mapper = session.getMapper(BoundaryMapper.class);
                var rows = mapper.list();
                assertFalse(rows.isEmpty());
                assertTrue(rows.stream().allMatch(r -> id.equals(r.get("tenant_id").toString())));
                var joined = mapper.join();
                assertEquals(3, joined.size());
                assertTrue(joined.stream().allMatch(r -> id.equals(r.get("tenant_id").toString())));
                assertEquals(List.of(id.equals("1000") ? "1400" : "2400"), mapper.subquery());
                assertEquals(
                        List.of(
                                id.equals("1000") ? "1400" : "2400",
                                id.equals("1000") ? "1400" : "2400"),
                        mapper.union());
            }
        }
    }

    @Test
    void missingContextBypassGlobalQueriesDdlAndMultipleStatementsAreRejected() {
        try (var session = factory.openSession(true)) {
            assertThrows(Exception.class, () -> session.getMapper(BoundaryMapper.class).list());
        }
        try (var context = tenant("1000");
                var session = factory.openSession(true)) {
            var mapper = session.getMapper(BoundaryMapper.class);
            assertThrows(Exception.class, mapper::bypass);
            assertThrows(Exception.class, mapper::globalUsers);
            assertThrows(Exception.class, mapper::ddl, "DDL must be rejected");
            assertThrows(Exception.class, mapper::multiple, "multiple statements must be rejected");
        }
    }

    @Test
    void writesUseServerTenantAndCannotMoveOrModifyOtherTenants() {
        try (var context = tenant("1000");
                var session = factory.openSession(true)) {
            var mapper = session.getMapper(BoundaryMapper.class);
            assertEquals(1, mapper.insert("8100", "Technical guard fixture"));
            assertEquals("1000", mapper.byId("8100").get("tenant_id").toString());
            assertNull(mapper.byId("2400"));
            assertEquals(0, mapper.rename("2400", "must-not-change"));
            assertEquals(0, mapper.delete("2400"));
            assertThrows(Exception.class, () -> mapper.explicitTenant("8101"));
            assertThrows(Exception.class, () -> mapper.moveTenant("8100"));
            assertEquals(1, mapper.rename("8100", "Updated own fixture"));
            assertEquals(1, mapper.delete("8100"));
        }
        try (var context = tenant("2000");
                var session = factory.openSession(true)) {
            assertEquals(
                    "Synthetic knowledge base",
                    session.getMapper(BoundaryMapper.class).byId("2400").get("name"));
        }
    }

    @Test
    void reusedExecutorDoesNotLeakAcrossTenantOrExceptionalWork() throws Exception {
        try (var pool = Executors.newSingleThreadExecutor()) {
            for (String id : List.of("1000", "2000")) {
                Runnable work;
                try (var context = tenant(id)) {
                    work =
                            ExecutionContexts.capture(
                                    () -> {
                                        try (var session = factory.openSession(true)) {
                                            assertTrue(
                                                    session
                                                            .getMapper(BoundaryMapper.class)
                                                            .list()
                                                            .stream()
                                                            .allMatch(
                                                                    r ->
                                                                            r.get("tenant_id")
                                                                                    .toString()
                                                                                    .equals(id)));
                                            throw new IllegalStateException("synthetic-end");
                                        }
                                    });
                }
                assertThrows(ExecutionException.class, () -> pool.submit(work).get());
                assertNull(pool.submit(ExecutionContexts::current).get());
            }
        }
    }

    @Test
    void signedCursorSeekIsStableForEqualTimesAndNewRows() {
        var clock = Clock.fixed(Instant.parse("2026-12-04T00:00:00Z"), ZoneOffset.UTC);
        var codec = new HmacCursorCodec(new byte[32], clock, Duration.ofMinutes(15));
        try (var context = tenant("1000");
                var session = factory.openSession(true)) {
            var mapper = session.getMapper(BoundaryMapper.class);
            var upper = mapper.upper();
            var scope = new CursorScope(ExecutionContexts.requireTenant(), "a".repeat(64));
            var upperPosition =
                    new CursorPosition(
                            upper.createdAt().toInstant(ZoneOffset.UTC),
                            new ResourceId(upper.id()));
            var window =
                    new CursorWindow(
                            new CursorPosition(Instant.EPOCH, new ResourceId("1")), upperPosition);
            List<String> seen = new ArrayList<>();
            String token;
            do {
                var rows =
                        mapper.page(
                                LocalDateTime.ofInstant(window.after().createdAt(), ZoneOffset.UTC),
                                window.after().id().value(),
                                LocalDateTime.ofInstant(
                                        window.upperBound().createdAt(), ZoneOffset.UTC),
                                window.upperBound().id().value(),
                                3);
                boolean hasMore = rows.size() > 2;
                var items = rows.subList(0, Math.min(2, rows.size()));
                seen.addAll(items.stream().map(PageRow::id).toList());
                token = null;
                if (hasMore) {
                    var last = items.getLast();
                    token =
                            codec.encode(
                                    scope,
                                    new CursorWindow(
                                            new CursorPosition(
                                                    last.createdAt().toInstant(ZoneOffset.UTC),
                                                    new ResourceId(last.id())),
                                            window.upperBound()));
                    window = codec.decode(scope, token);
                    mapper.insert("9007199254740996", "cursor-new-after-watermark");
                }
            } while (token != null);
            assertEquals(List.of("9007199254740993", "9007199254740994", "9007199254740995"), seen);
            assertEquals(3, new HashSet<>(seen).size());
        }
    }

    @Test
    void actualBootDatabaseWiringUsesUtcReadCommittedAndTenantPlugin() {
        new org.springframework.boot.test.context.runner.ApplicationContextRunner()
                .withUserConfiguration(RuntimeConfiguration.class, DatabaseConfiguration.class)
                .withConfiguration(
                        org.springframework.boot.autoconfigure.AutoConfigurations.of(
                                com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration
                                        .class))
                .withPropertyValues(
                        "APP_ENV=test",
                        "CSKB_DB_ENABLED=true",
                        "ID_NODE=902",
                        "ID_NODE_LOCK_DIR=target/test-node-leases/db-wiring")
                .run(
                        context -> {
                            assertNull(context.getStartupFailure());
                            var source = context.getBean(javax.sql.DataSource.class);
                            try (var connection = source.getConnection();
                                    var statement = connection.createStatement();
                                    var rows =
                                            statement.executeQuery("SELECT @@session.time_zone")) {
                                assertEquals(
                                        java.sql.Connection.TRANSACTION_READ_COMMITTED,
                                        connection.getTransactionIsolation());
                                assertTrue(rows.next());
                                assertEquals("+00:00", rows.getString(1));
                            }
                            var wired = context.getBean(SqlSessionFactory.class);
                            wired.getConfiguration().addMapper(BoundaryMapper.class);
                            try (var ignored = tenant("1000");
                                    var session = wired.openSession(true)) {
                                var rows = session.getMapper(BoundaryMapper.class).list();
                                assertFalse(rows.isEmpty());
                                assertTrue(
                                        rows.stream()
                                                .allMatch(
                                                        row ->
                                                                row.get("tenant_id")
                                                                        .toString()
                                                                        .equals("1000")));
                            }
                        });
    }
}
