package com.zhuxing.cskb.boot.knowledge;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.context.RequestContext;
import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.knowledge.api.KnowledgeDeletion;
import com.zhuxing.cskb.knowledge.application.gateway.DocumentMutationGateway;
import com.zhuxing.cskb.knowledge.application.service.KnowledgeDeletionApplicationService;
import com.zhuxing.cskb.knowledge.domain.model.DocumentData.*;
import com.zhuxing.cskb.knowledge.infrastructure.persistence.mapper.*;
import com.zhuxing.cskb.knowledge.infrastructure.persistence.repository.*;
import com.zhuxing.cskb.platform.infrastructure.context.ExecutionContexts;
import com.zhuxing.cskb.platform.infrastructure.logging.Correlation;
import com.zhuxing.cskb.platform.infrastructure.tenant.TenantSqlPlugins;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.apache.ibatis.session.LocalCacheScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Real migrated MySQL; each test creates and removes its own tenant, never seeded business rows.
 */
abstract class KnowledgeMySqlFixture {
    static final String SHA = "a".repeat(64);
    static final String GENERATION = "knowledge-it-current";
    static final String OLD_GENERATION = "knowledge-it-old";
    private static final AtomicLong IDS =
            new AtomicLong(
                    780000000000000000L + ThreadLocalRandom.current().nextLong(1000000000000000L));
    static DataSource source;
    static DataSourceTransactionManager manager;
    static SqlSessionTemplate sql;
    TransactionTemplate tx;
    JdbcTemplate jdbc;
    ResourceId tenant;
    ResourceId member;
    ResourceId user;
    ResourceId profile;
    ResourceId kb;
    ResourceId document;
    ResourceId neighbourDocument;
    DocumentMapper documentMapper;
    DocumentVersionMapper versionMapper;
    IndexBuildMapper buildMapper;
    KnowledgeDeletionMapper deletionMapper;
    MybatisDocumentRepository documents;
    MybatisManifestRepository manifests;
    MybatisIndexBuildRepository builds;
    MybatisKnowledgeDeletionRepository deletionRepository;
    KnowledgeDeletion deletion;
    Artifact historical;
    Artifact current;
    Artifact unpublished;
    Artifact neighbour;
    ResourceId oldGenerationBuild;
    final List<Artifact> artifacts = new ArrayList<>();
    final List<String> auditedActions = new ArrayList<>();

    record Artifact(
            ResourceId documentId,
            ResourceId versionId,
            ResourceId fileId,
            ResourceId manifestId,
            ResourceId buildId,
            ResourceId chunkId,
            ResourceId jobId,
            String prefix) {}

    static ResourceId next() {
        return new ResourceId(Long.toString(IDS.incrementAndGet()));
    }

    @BeforeAll
    static void factory() throws Exception {
        String url = System.getenv("CSKB_BACKEND_JDBC_URL");
        String password = System.getenv("CSKB_BACKEND_JDBC_PASSWORD");
        if (url == null || url.isBlank() || password == null) {
            throw new IllegalStateException("REAL_MYSQL_CONFIGURATION_REQUIRED");
        }
        source = new DriverManagerDataSource(url, "cskb_java", password);
        manager = new DataSourceTransactionManager(source);
        var config = new MybatisConfiguration();
        config.setMapUnderscoreToCamelCase(true);
        config.setLocalCacheScope(LocalCacheScope.STATEMENT);
        config.setLogImpl(org.apache.ibatis.logging.nologging.NoLoggingImpl.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(config);
        factory.setPlugins(TenantSqlPlugins.create());
        factory.setMapperLocations(
                new PathMatchingResourcePatternResolver()
                        .getResources("classpath*:mapper/knowledge/*.xml"));
        sql = new SqlSessionTemplate(Objects.requireNonNull(factory.getObject()));
    }

    ExecutionContexts.Scope context() {
        return context(tenant, member);
    }

    ExecutionContexts.Scope context(ResourceId tenantId, ResourceId memberId) {
        return ExecutionContexts.open(
                new ExecutionContext(
                        Correlation.create(
                                RequestContext.Origin.JOB, "knowledge-it-" + next().value(), null),
                        new TenantContext(tenantId, memberId)));
    }

    @BeforeEach
    void fixture() {
        jdbc = new JdbcTemplate(source);
        tx = new TransactionTemplate(manager);
        tx.setTimeout(15);
        tenant = next();
        member = next();
        user = next();
        profile = next();
        kb = next();
        document = next();
        neighbourDocument = next();
        documentMapper = sql.getMapper(DocumentMapper.class);
        versionMapper = sql.getMapper(DocumentVersionMapper.class);
        buildMapper = sql.getMapper(IndexBuildMapper.class);
        deletionMapper = sql.getMapper(KnowledgeDeletionMapper.class);
        documents =
                new MybatisDocumentRepository(
                        documentMapper, versionMapper, sql.getMapper(DocumentChunkMapper.class));
        manifests =
                new MybatisManifestRepository(
                        sql.getMapper(DocumentManifestMapper.class),
                        sql.getMapper(DocumentChunkMapper.class),
                        versionMapper);
        builds = new MybatisIndexBuildRepository(buildMapper);
        deletionRepository =
                new MybatisKnowledgeDeletionRepository(deletionMapper, new ObjectMapper());
        jdbc.update(
                "INSERT INTO"
                    + " tenants(id,code,name,status,timezone,retrieval_generation,retention_policy_json)"
                    + " VALUES (?,?,'knowledge"
                    + " fixture','ACTIVE','UTC',?,JSON_OBJECT('schemaVersion',1))",
                tenant.value(),
                "knowledge-it-" + tenant.value(),
                GENERATION);
        jdbc.update(
                "INSERT INTO users(id,login_name_normalized,display_name,password_hash,status)"
                        + " VALUES (?,?,'knowledge fixture','fixture-not-a-login','ACTIVE')",
                user.value(),
                "knowledge-it-" + user.value());
        jdbc.update(
                "INSERT INTO tenant_members(id,tenant_id,user_id,status) VALUES (?,?,?,'ACTIVE')",
                member.value(),
                tenant.value(),
                user.value());
        jdbc.update(
                "INSERT INTO"
                    + " model_profiles(id,tenant_id,name,model_type,provider_code,model_name,endpoint_ref,secret_ref,"
                    + "embedding_dimension,max_input_tokens,parameters_json,data_policy_label,status,profile_revision,config_signature)"
                    + " VALUES (?,?,'knowledge"
                    + " fixture','EMBEDDING','fixture','fixture','fixture','fixture',3,8000,"
                    + "JSON_OBJECT('schemaVersion',1),'synthetic','ACTIVE',1,?)",
                profile.value(),
                tenant.value(),
                SHA);
        jdbc.update(
                "UPDATE tenants SET active_embedding_profile_id=? WHERE id=?",
                profile.value(),
                tenant.value());
        jdbc.update(
                "INSERT INTO"
                    + " knowledge_bases(id,tenant_id,name,description,status,row_version,default_retrieval_profile_json)"
                    + " VALUES (?,?,'knowledge fixture','private"
                    + " fixture','ACTIVE',1,JSON_OBJECT('schemaVersion',1))",
                kb.value(),
                tenant.value());
        jdbc.update(
                "INSERT INTO kb_members(id,tenant_id,kb_id,member_id,kb_role,granted_by,granted_at)"
                        + " VALUES (?,?,?,?,'EDITOR',?,UTC_TIMESTAMP(3))",
                next().value(),
                tenant.value(),
                kb.value(),
                member.value(),
                member.value());
        try (var scope = context()) {
            tx.executeWithoutResult(
                    ignored -> {
                        documents.tenant(tenant, true);
                        documents.lockKnowledgeBase(tenant, kb);
                        insertDocument(document);
                        insertDocument(neighbourDocument);
                        historical = addArtifact(document, null, null, 1, "old private text");
                        manifests.retire(tenant, historical.manifestId());
                        builds.retireManifestActive(tenant, historical.manifestId());
                        current =
                                addArtifact(
                                        document,
                                        historical.versionId(),
                                        historical.fileId(),
                                        1,
                                        "authoritative MySQL text");
                        unpublished =
                                addArtifact(document, null, null, 2, "unpublished private text");
                        neighbour =
                                addArtifact(
                                        neighbourDocument, null, null, 1, "neighbour MySQL text");
                        // Fixture publication through persistence only. H2 production policy stays
                        // fail closed.
                        documents.publish(
                                tenant,
                                member,
                                documents.document(tenant, document, true),
                                current.versionId());
                        documents.publish(
                                tenant,
                                member,
                                documents.document(tenant, neighbourDocument, true),
                                neighbour.versionId());
                        oldGenerationBuild = next();
                        var old =
                                build(
                                        oldGenerationBuild,
                                        current.manifestId(),
                                        current.jobId(),
                                        OLD_GENERATION);
                        builds.insert(tenant, old);
                        builds.activate(tenant, old);
                        builds.retireManifestActive(tenant, current.manifestId());
                        // Reactivate only the current generation; keep the old generation in
                        // historical inventory.
                        jdbc.update(
                                "UPDATE index_builds SET status='READY',active_slot=NULL WHERE"
                                        + " tenant_id=? AND id=?",
                                tenant.value(),
                                current.buildId().value());
                        builds.activate(tenant, builds.find(tenant, current.buildId(), true));
                    });
        }
        var target =
                new KnowledgeDeletionApplicationService(
                        documents,
                        deletionRepository,
                        (t, m, k, capability) -> {
                            throw new AssertionError("TRUSTED_REPLAY_MUST_NOT_CALL_H1");
                        },
                        new DocumentMutationGateway() {
                            public ResourceId publication(
                                    ResourceId t,
                                    ResourceId m,
                                    ResourceId d,
                                    ResourceId v,
                                    long expected,
                                    String key,
                                    Supplier<ResourceId> work) {
                                throw new AssertionError("DELETION_MUST_NOT_PUBLISH");
                            }

                            public void changed(
                                    ResourceId t, ResourceId m, ResourceId d, String action) {
                                if (!TransactionSynchronizationManager.isActualTransactionActive())
                                    throw new AssertionError("AUDIT_MUST_JOIN_TRANSACTION");
                                auditedActions.add(action);
                            }
                        });
        var proxy = new ProxyFactory(target);
        proxy.addAdvice(
                new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        deletion = (KnowledgeDeletion) proxy.getProxy();
    }

    private void insertDocument(ResourceId id) {
        documents.insertDocument(
                tenant,
                member,
                new Document(id, kb, "private fixture", "DRAFT", null, 1, 1, Instant.now()));
    }

    Artifact addArtifact(
            ResourceId doc, ResourceId version, ResourceId file, int versionNo, String text) {
        if (version == null) {
            version = next();
            file = next();
            jdbc.update(
                    "INSERT INTO"
                        + " file_objects(id,tenant_id,kb_id,uploaded_by,bucket,object_key,original_name,declared_mime,"
                        + "expected_size,actual_size,sha256,status,upload_expires_at,idempotency_key)"
                        + " VALUES"
                        + " (?,?,?,?,'fixture',?,'fixture.txt','text/plain',1,1,?,'VERIFIED',UTC_TIMESTAMP(3),?)",
                    file.value(),
                    tenant.value(),
                    kb.value(),
                    member.value(),
                    "quarantine/" + tenant.value() + "/" + file.value(),
                    SHA,
                    "knowledge-it-" + file.value());
            documents.insertVersion(
                    tenant,
                    member,
                    new Version(
                            version,
                            doc,
                            file,
                            versionNo,
                            "STORED",
                            null,
                            null,
                            "parser-v1",
                            "chunk-v1",
                            SHA,
                            null,
                            null,
                            null,
                            Instant.now()));
            documents.advanceVersion(tenant, documents.document(tenant, doc, true), member);
        }
        var job = next();
        var manifest = next();
        var build = next();
        var chunk = next();
        String prefix =
                "artifacts/"
                        + tenant.value()
                        + "/"
                        + version.value()
                        + "/"
                        + manifest.value()
                        + "/";
        var artifact = new Artifact(doc, version, file, manifest, build, chunk, job, prefix);
        artifacts.add(artifact);
        jdbc.update(
                "INSERT INTO"
                    + " ingest_jobs(id,tenant_id,document_id,version_id,job_type,status,stage,input_snapshot_json,idempotency_key,trace_id)"
                    + " VALUES"
                    + " (?,?,?,?,'INGEST','VALIDATING','VALIDATING',JSON_OBJECT('schemaVersion',1),?,'knowledge-it')",
                job.value(),
                tenant.value(),
                doc.value(),
                version.value(),
                "knowledge-it-" + job.value());
        documents.attachCurrentJob(tenant, doc, version, job);
        manifests.insert(
                tenant,
                new Manifest(
                        manifest,
                        version,
                        job,
                        1,
                        1,
                        "STAGING",
                        prefix + "manifest.json",
                        SHA,
                        SHA,
                        "parser-v1",
                        "chunk-v1",
                        1,
                        0,
                        "{\"schemaVersion\":1,\"chunkObjectKeys\":[\""
                                + prefix
                                + "chunks/part.json\"]}"));
        manifests.insertChunks(tenant, List.of(chunk(chunk, artifact, 0, text)));
        manifests.validated(tenant, manifest, 1);
        manifests.activate(tenant, manifest);
        manifests.activateVersion(tenant, doc, version, manifest, 1, 1, text.length());
        var value = build(build, manifest, job, GENERATION);
        builds.insert(tenant, value);
        builds.activate(tenant, value);
        return artifact;
    }

    Chunk chunk(ResourceId chunk, Artifact artifact, int ordinal, String text) {
        return new Chunk(
                chunk,
                kb,
                artifact.documentId(),
                artifact.versionId(),
                artifact.manifestId(),
                ordinal,
                text,
                SHA,
                1,
                0,
                text.length(),
                1,
                1,
                "private heading",
                "PARAGRAPH",
                "{\"schemaVersion\":1,\"label\":\"private anchor\"}",
                "NORMAL",
                Instant.now());
    }

    Build build(ResourceId id, ResourceId manifest, ResourceId job, String generation) {
        return new Build(
                id,
                manifest,
                job,
                generation,
                1,
                1,
                SHA,
                3,
                "knowledge-it-" + id.value(),
                "READY",
                1,
                1,
                SHA);
    }

    @AfterEach
    void removeFixture() {
        if (jdbc == null || tenant == null) return;
        String t = tenant.value();
        jdbc.update("UPDATE documents SET published_version_id=NULL WHERE tenant_id=?", t);
        jdbc.update(
                "UPDATE document_versions SET active_manifest_id=NULL,current_job_id=NULL WHERE"
                        + " tenant_id=?",
                t);
        jdbc.update("UPDATE ingest_jobs SET manifest_id=NULL WHERE tenant_id=?", t);
        jdbc.update("DELETE FROM index_builds WHERE tenant_id=?", t);
        jdbc.update("DELETE FROM document_chunks WHERE tenant_id=?", t);
        jdbc.update("DELETE FROM document_manifests WHERE tenant_id=?", t);
        jdbc.update("DELETE FROM ingest_jobs WHERE tenant_id=?", t);
        jdbc.update("DELETE FROM document_versions WHERE tenant_id=?", t);
        jdbc.update("DELETE FROM documents WHERE tenant_id=?", t);
        jdbc.update("DELETE FROM file_objects WHERE tenant_id=?", t);
        jdbc.update("DELETE FROM kb_members WHERE tenant_id=?", t);
        jdbc.update("DELETE FROM knowledge_bases WHERE tenant_id=?", t);
        jdbc.update("UPDATE tenants SET active_embedding_profile_id=NULL WHERE id=?", t);
        jdbc.update("DELETE FROM model_profiles WHERE tenant_id=?", t);
        jdbc.update("DELETE FROM tenant_members WHERE tenant_id=?", t);
        jdbc.update("DELETE FROM tenants WHERE id=?", t);
        jdbc.update("DELETE FROM users WHERE id=?", user.value());
    }
}
