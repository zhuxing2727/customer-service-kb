package com.zhuxing.cskb.boot.ingestion;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import com.zhuxing.cskb.common.context.*;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.ingestion.domain.model.IngestJob;
import com.zhuxing.cskb.ingestion.infrastructure.persistence.mapper.IngestJobMapper;
import com.zhuxing.cskb.ingestion.infrastructure.persistence.repository.MybatisIngestJobRepository;
import com.zhuxing.cskb.platform.infrastructure.context.ExecutionContexts;
import com.zhuxing.cskb.platform.infrastructure.logging.Correlation;
import com.zhuxing.cskb.platform.infrastructure.tenant.TenantSqlPlugins;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Harness seeds tenant 1000/member 1301. Each test owns its KB/document/job and removes only those.
 */
abstract class IngestionMySqlFixture {
    private static final AtomicLong IDS = new AtomicLong(System.currentTimeMillis() * 1000);
    static DataSource source;
    static SqlSessionTemplate sql;
    static TransactionTemplate tx;
    JdbcTemplate jdbc;
    IngestJobMapper mapper;
    MybatisIngestJobRepository jobs;
    String kbId;
    String documentId;
    String jobId;
    Instant now;

    static String next() {
        return Long.toString(IDS.incrementAndGet());
    }

    @BeforeAll
    static void factory() throws Exception {
        String url = System.getenv("CSKB_BACKEND_JDBC_URL");
        String password = System.getenv("CSKB_BACKEND_JDBC_PASSWORD");
        if (url == null || password == null)
            throw new IllegalStateException("REAL_MYSQL_CONFIGURATION_REQUIRED");
        source = new DriverManagerDataSource(url, "cskb_java", password);
        tx = new TransactionTemplate(new DataSourceTransactionManager(source));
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
                        .getResources("classpath*:mapper/ingestion/*.xml"));
        sql = new SqlSessionTemplate(Objects.requireNonNull(factory.getObject()));
    }

    ExecutionContexts.Scope context(String tenant) {
        return ExecutionContexts.open(
                new ExecutionContext(
                        Correlation.create(
                                RequestContext.Origin.JOB, "ingestion-it-" + next(), null),
                        new TenantContext(new ResourceId(tenant), null)));
    }

    @BeforeEach
    void fixture() {
        jdbc = new JdbcTemplate(source);
        mapper = sql.getMapper(IngestJobMapper.class);
        jobs = new MybatisIngestJobRepository(mapper);
        kbId = next();
        documentId = next();
        jobId = next();
        now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        jdbc.update(
                "INSERT INTO"
                    + " knowledge_bases(id,tenant_id,name,status,default_retrieval_profile_json)"
                    + " VALUES (?,1000,'ingestion test','ACTIVE',JSON_OBJECT('schemaVersion',1))",
                kbId);
        jdbc.update(
                "INSERT INTO documents(id,tenant_id,kb_id,title,state) VALUES (?,1000,?,'ingestion"
                        + " test','DRAFT')",
                documentId,
                kbId);
        try (var scope = context("1000")) {
            tx.executeWithoutResult(
                    ignored -> {
                        var j = new IngestJob();
                        j.id = jobId;
                        j.tenantId = "1000";
                        j.documentId = documentId;
                        j.jobType = "INGEST";
                        j.status = "RUNNING";
                        j.stage = "INDEXING";
                        j.attempt = 2;
                        j.maxAttempts = 3;
                        j.fencingToken = 7;
                        j.workerId = "ingestion-it-worker";
                        j.leaseExpiresAt = now.plusSeconds(60);
                        j.rowVersion = 1;
                        j.createdBy = "1301";
                        j.inputSnapshotJson = "{\"schemaVersion\":1}";
                        j.idempotencyKey = "ingestion-it-" + jobId;
                        j.traceId = "ingestion-it";
                        jobs.insert(j);
                    });
        }
    }

    @AfterEach
    void removeFixture() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM ingest_jobs WHERE tenant_id=1000 AND id=?", jobId);
        jdbc.update("DELETE FROM documents WHERE tenant_id=1000 AND id=?", documentId);
        jdbc.update("DELETE FROM knowledge_bases WHERE tenant_id=1000 AND id=?", kbId);
    }

    int accept(int attempt, long fence, String worker, Instant instant) {
        try (var scope = context("1000")) {
            return Objects.requireNonNull(
                    tx.execute(
                            ignored ->
                                    mapper.acceptCompletionFence(
                                            "1000", jobId, attempt, fence, worker, instant)));
        }
    }
}
