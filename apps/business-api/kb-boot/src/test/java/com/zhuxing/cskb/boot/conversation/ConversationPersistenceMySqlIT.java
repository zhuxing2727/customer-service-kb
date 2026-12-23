package com.zhuxing.cskb.boot.conversation;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.common.context.*;
import com.zhuxing.cskb.common.error.*;
import com.zhuxing.cskb.common.id.*;
import com.zhuxing.cskb.conversation.api.*;
import com.zhuxing.cskb.conversation.application.gateway.*;
import com.zhuxing.cskb.conversation.application.service.*;
import com.zhuxing.cskb.conversation.domain.model.ConversationModels.*;
import com.zhuxing.cskb.conversation.domain.model.TurnExecution;
import com.zhuxing.cskb.conversation.domain.model.TurnStatus;
import com.zhuxing.cskb.conversation.domain.policy.*;
import com.zhuxing.cskb.conversation.infrastructure.persistence.mapper.*;
import com.zhuxing.cskb.conversation.infrastructure.persistence.repository.*;
import com.zhuxing.cskb.platform.infrastructure.context.ExecutionContexts;
import com.zhuxing.cskb.platform.infrastructure.tenant.TenantSqlPlugins;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.*;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

/**
 * Real MP SQL and tenant interceptor; each fixture is rolled back, no learner predicate changes.
 */
class ConversationPersistenceMySqlIT {
    private static final AtomicLong IDS = new AtomicLong(987000000);
    private static DataSourceTransactionManager manager;
    private static SqlSessionTemplate sql;
    private static JdbcTemplate jdbc;
    private final ResourceId tenant = id("1000"), member = id("1301");
    private final Instant now = Instant.parse("2026-12-07T12:00:00Z");
    private final ExecutionContext context =
            new ExecutionContext(
                    new RequestContext(
                            "conversation-mysql-it",
                            "1".repeat(32),
                            "2".repeat(16),
                            RequestContext.Origin.JOB),
                    new TenantContext(tenant, member));
    private ResourceId session, turn, user, assistant, kb;
    private List<Source> dependencies;
    private TransactionStatus transaction;
    private ExecutionContexts.Scope scope;
    private MybatisConversationRepository repository;
    private MybatisConversationRetentionRepository retentionRepository;
    private ConversationApplicationService application;
    private ConversationRetention retention;
    private ConversationKnowledgeGateway knowledge;

    private static ResourceId id(String s) {
        return new ResourceId(s);
    }

    private static ResourceId next() {
        return id(Long.toString(IDS.incrementAndGet()));
    }

    @BeforeAll
    static void factory() throws Exception {
        String url = System.getenv("CSKB_BACKEND_JDBC_URL"),
                password = System.getenv("CSKB_BACKEND_JDBC_PASSWORD");
        if (url == null || password == null)
            throw new IllegalStateException("REAL_MYSQL_CONFIGURATION_REQUIRED");
        var source = new DriverManagerDataSource(url, "cskb_java", password);
        jdbc = new JdbcTemplate(source);
        manager = new DataSourceTransactionManager(source);
        var config = new MybatisConfiguration();
        config.setMapUnderscoreToCamelCase(true);
        config.setLocalCacheScope(org.apache.ibatis.session.LocalCacheScope.STATEMENT);
        config.setLogImpl(org.apache.ibatis.logging.nologging.NoLoggingImpl.class);
        for (var mapper :
                List.of(
                        ChatSessionMapper.class,
                        ChatTurnMapper.class,
                        ChatMessageMapper.class,
                        TurnSourceMapper.class,
                        MessageCitationMapper.class,
                        MessageFeedbackMapper.class,
                        ConversationRetentionMapper.class)) config.addMapper(mapper);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(config);
        factory.setPlugins(TenantSqlPlugins.create());
        factory.setMapperLocations(
                new PathMatchingResourcePatternResolver()
                        .getResources("classpath*:mapper/conversation/*.xml"));
        sql = new SqlSessionTemplate(Objects.requireNonNull(factory.getObject()));
    }

    @BeforeEach
    void fixture() {
        scope = ExecutionContexts.open(context);
        transaction = manager.getTransaction(new DefaultTransactionDefinition());
        var clock = Clock.fixed(now, ZoneOffset.UTC);
        repository =
                new MybatisConversationRepository(
                        sql.getMapper(ChatSessionMapper.class),
                        sql.getMapper(ChatTurnMapper.class),
                        sql.getMapper(ChatMessageMapper.class),
                        sql.getMapper(TurnSourceMapper.class),
                        sql.getMapper(MessageCitationMapper.class),
                        sql.getMapper(MessageFeedbackMapper.class),
                        new ObjectMapper(),
                        ConversationPersistenceMySqlIT::next,
                        clock);
        retentionRepository =
                new MybatisConversationRetentionRepository(
                        sql.getMapper(ConversationRetentionMapper.class), repository);
        knowledge = mock(ConversationKnowledgeGateway.class);
        application =
                new ConversationApplicationService(
                        repository,
                        knowledge,
                        mock(ConversationExecutionGateway.class),
                        mock(ConversationIdempotencyGateway.class),
                        mock(ConversationDeletionGateway.class),
                        mock(ConversationCursorGateway.class),
                        mock(RetrievalGateway.class),
                        mock(AiGenerationGateway.class),
                        new TransactionTemplate(manager),
                        new TerminalReleasePolicy(),
                        ConversationPersistenceMySqlIT::next,
                        clock);
        retention =
                new ConversationRetentionApplicationService(
                        retentionRepository, application, new TransactionTemplate(manager));
        session = next();
        turn = next();
        user = next();
        assistant = next();
        kb = next();
        jdbc.update(
                "INSERT INTO"
                    + " knowledge_bases(id,tenant_id,name,status,default_retrieval_profile_json)"
                    + " VALUES (?,1000,'conversation"
                    + " test','ACTIVE',JSON_OBJECT('schemaVersion',1))",
                kb.value());
        dependencies = List.of(evidence("quoted"), evidence("unquoted"));
        repository.createSession(
                new Session(
                        session,
                        tenant,
                        member,
                        "sensitive chat title",
                        List.of(kb),
                        null,
                        0,
                        1,
                        "ACTIVE",
                        now));
        repository.createTurn(
                new TurnCreation(
                        new Turn(
                                turn,
                                tenant,
                                session,
                                member,
                                1,
                                "mysql-" + turn.value(),
                                "a".repeat(64),
                                TurnStatus.CREATED,
                                null,
                                "conversation-fixture",
                                1,
                                now,
                                now,
                                null),
                        null,
                        "rag-v1",
                        "USD",
                        BigDecimal.ZERO,
                        "1".repeat(32),
                        null));
        // Production reserve persists execution before retrieval merges the evidence snapshot.
        var executions =
                new MybatisTurnExecutionRepository(
                        sql.getMapper(ChatTurnMapper.class), new ObjectMapper());
        var reserved =
                new TurnExecution(
                        id("700"),
                        1,
                        "c".repeat(64),
                        "rag-v1",
                        2000,
                        "USD",
                        "chat.fixture." + turn.value(),
                        "fixture-lease");
        executions.save(tenant, turn, reserved);
        assertEquals(reserved, executions.load(tenant, turn));
        assertTrue(repository.claim(tenant, session, turn, 2));
        repository.insertMessage(
                new Message(
                        user,
                        tenant,
                        session,
                        turn,
                        "USER",
                        1,
                        "sensitive question",
                        "FINAL",
                        now));
        repository.insertMessage(
                new Message(
                        assistant,
                        tenant,
                        session,
                        turn,
                        "ASSISTANT",
                        2,
                        "derived answer [1]",
                        "FINAL",
                        now));
        assertTrue(
                repository.transition(
                        tenant, turn, TurnStatus.CREATED, TurnStatus.RETRIEVING, null, null, now));
        repository.saveSources(tenant, turn, dependencies, "{\"schemaVersion\":1}");
        assertNotNull(repository.turn(tenant, turn, false).evidenceSnapshotJson());
        assertEquals(reserved, executions.load(tenant, turn));
        repository.saveCitations(
                tenant, assistant, List.of(new Citation(1, dependencies.getFirst())));
        repository.feedback(
                tenant, member, new Feedback(assistant, "DOWN", "OTHER", "sensitive feedback"));
        assertTrue(
                repository.transition(
                        tenant,
                        turn,
                        TurnStatus.RETRIEVING,
                        TurnStatus.COMPLETED,
                        null,
                        null,
                        now));
    }

    private Source evidence(String label) {
        ResourceId document = next(),
                file = next(),
                version = next(),
                job = next(),
                manifest = next(),
                chunk = next(),
                build = next();
        jdbc.update(
                "INSERT INTO documents(id,tenant_id,kb_id,title,state) VALUES (?,1000,?,?,'DRAFT')",
                document.value(),
                kb.value(),
                label);
        jdbc.update(
                "INSERT INTO"
                    + " file_objects(id,tenant_id,kb_id,uploaded_by,bucket,object_key,original_name,declared_mime,expected_size,status,upload_expires_at,idempotency_key)"
                    + " VALUES"
                    + " (?,1000,?,1301,'fixture',?,'test.txt','text/plain',10,'VERIFIED',UTC_TIMESTAMP(3),?)",
                file.value(),
                kb.value(),
                "conversation/" + file.value(),
                file.value());
        jdbc.update(
                "INSERT INTO"
                    + " document_versions(id,tenant_id,document_id,file_object_id,version_no,processing_status,parser_profile,chunk_profile)"
                    + " VALUES (?,1000,?,?,1,'STORED','fixture','fixture')",
                version.value(),
                document.value(),
                file.value());
        jdbc.update(
                "INSERT INTO"
                    + " ingest_jobs(id,tenant_id,job_type,document_id,version_id,status,stage,input_snapshot_json,idempotency_key,trace_id)"
                    + " VALUES"
                    + " (?,1000,'INGEST',?,?,'QUEUED','QUEUED',JSON_OBJECT('schemaVersion',1),?,'conversation-it')",
                job.value(),
                document.value(),
                version.value(),
                job.value());
        jdbc.update(
                "INSERT INTO"
                    + " document_manifests(id,tenant_id,version_id,job_id,attempt,fencing_token,status,manifest_object_key,manifest_sha256,content_signature,parser_signature,chunk_signature,chunk_count,index_targets_json)"
                    + " VALUES"
                    + " (?,1000,?,?,1,1,'STAGING',?,REPEAT('a',64),REPEAT('b',64),'fixture','fixture',1,JSON_OBJECT('schemaVersion',1))",
                manifest.value(),
                version.value(),
                job.value(),
                "conversation/" + manifest.value());
        jdbc.update(
                "INSERT INTO"
                    + " document_chunks(id,tenant_id,kb_id,document_id,version_id,manifest_id,chunk_ordinal,content,content_sha256,token_count,char_start,char_end,block_type,anchor_json,source_quality)"
                    + " VALUES"
                    + " (?,1000,?,?,?,?,0,?,?,10,0,10,'PARAGRAPH',JSON_OBJECT('schemaVersion',1),'NORMAL')",
                chunk.value(),
                kb.value(),
                document.value(),
                version.value(),
                manifest.value(),
                label,
                EvidencePolicy.hash(label));
        jdbc.update(
                "INSERT INTO"
                    + " index_builds(id,tenant_id,manifest_id,job_id,generation,attempt,fencing_token,embedding_signature,dimension,physical_index_ref,status,expected_chunks)"
                    + " VALUES"
                    + " (?,1000,?,?,'conversation-fixture',1,1,REPEAT('d',64),3,'fixture-index','STAGING',1)",
                build.value(),
                manifest.value(),
                job.value());
        return new Source(
                kb,
                document,
                version,
                manifest,
                chunk,
                build,
                "conversation-fixture",
                EvidencePolicy.hash(label),
                1,
                label,
                "sensitive title",
                new Location(null, null, "sensitive heading", 0, 10),
                10,
                "AVAILABLE");
    }

    @Test
    void mapperRoundTripIncludesUnquotedSourcesAndProtectsOwnerAndTenant() {
        assertEquals(turn, repository.byKey(tenant, session, "mysql-" + turn.value()).id());
        assertEquals(2, repository.sources(tenant, turn).size());
        assertEquals(
                1,
                repository.citations(tenant, assistant, repository.sources(tenant, turn)).size());
        assertNull(repository.session(tenant, id("1302"), session, false));
        assertEquals(
                member, application.requireModelCallOwner(new TenantContext(tenant, null), turn));
        assertThrows(
                BusinessException.class,
                () ->
                        application.requireModelCallOwner(
                                new TenantContext(tenant, id("1302")), turn));
        assertThrows(
                BusinessException.class,
                () ->
                        application.turn(
                                context.withTenant(new TenantContext(tenant, id("1302"))), turn));
        scope.close();
        scope = null;
        var other = context.withTenant(new TenantContext(id("2000"), id("2301")));
        try (var ignored = ExecutionContexts.open(other)) {
            assertNull(repository.turn(id("2000"), turn, false));
            // Deliberately omit a tenant predicate: BaseMapper must still be intercepted.
            assertNull(sql.getMapper(ChatTurnMapper.class).selectById(turn.value()));
            assertNull(repository.turn(tenant, turn, false));
        }
        assertThrows(
                RuntimeException.class,
                () -> sql.getMapper(ChatTurnMapper.class).selectById(turn.value()));
    }

    @Test
    void historicalAnswerIsMaskedWhenAnyUnquotedDependencyIsDenied() {
        assertNotNull(repository.turn(tenant, turn, false).evidenceSnapshotJson());
        assertEquals("derived answer [1]", repository.assistant(tenant, turn).content());
        assertEquals(2, repository.sources(tenant, turn).size());
        assertTrue(
                repository.sources(tenant, turn).stream()
                        .allMatch(source -> "AVAILABLE".equals(source.state())));
        assertNull(application.turn(context, turn).content()); // Default false is fail-closed.
        verify(knowledge).recheck(eq(context), anyList(), eq(true));
        when(knowledge.recheck(eq(context), anyList(), eq(true)))
                .thenAnswer(
                        invocation -> {
                            List<ConversationSource> full = invocation.getArgument(1);
                            assertEquals(2, full.size());
                            return full.stream()
                                    .noneMatch(
                                            s ->
                                                    s.documentId()
                                                            .equals(
                                                                    dependencies
                                                                            .getLast()
                                                                            .documentId()));
                        });
        assertEquals("REDACTED", application.turn(context, turn).contentStatus());
        assertEquals("RESTRICTED", application.citation(context, assistant, 1).status());
        doReturn(true).when(knowledge).recheck(eq(context), anyList(), eq(true));
        assertEquals("derived answer [1]", application.turn(context, turn).content());
    }

    @Test
    void deletionByUnquotedDocumentRedactsDerivedAnswerCitationsAndFeedback() {
        ResourceId unquoted = dependencies.getLast().documentId();
        assertFalse(retention.documentContentAbsent(context, unquoted));
        retention.deleteDocumentContent(context, unquoted);
        assertTrue(retention.documentContentAbsent(context, unquoted));
        assertEquals("REDACTED", repository.assistant(tenant, turn).contentStatus());
        assertTrue(
                repository.sources(tenant, turn).stream()
                        .allMatch(s -> "DELETED".equals(s.state())));
        assertEquals(
                0,
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM message_feedback WHERE message_id=? AND (comment IS"
                                + " NOT NULL OR reason_code IS NOT NULL)",
                        Integer.class,
                        assistant.value()));
        assertEquals(
                1,
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM message_citations WHERE message_id=? AND"
                                + " excerpt_snapshot IS NULL AND document_title_snapshot='' AND"
                                + " JSON_LENGTH(location_snapshot_json)=1",
                        Integer.class,
                        assistant.value()));
        retention.deleteKnowledgeBaseContent(context, kb);
        assertTrue(retention.knowledgeBaseContentAbsent(context, kb));
    }

    @Test
    void chatDeletionBlocksMetadataAndLeavesContentFreeTombstone() {
        retention.blockChat(context, session);
        assertNull(repository.session(tenant, member, session, false));
        retention.deleteChatContent(context, session);
        assertTrue(retention.chatContentAbsent(context, session));
        assertEquals("DELETED", repository.sessionForControl(tenant, session, false).status());
        assertEquals("", repository.sessionForControl(tenant, session, false).title());
        assertTrue(
                repository.turnMessages(tenant, turn).stream()
                        .allMatch(m -> m.content().isEmpty()));
    }

    @AfterEach
    void rollback() {
        try {
            if (transaction != null && !transaction.isCompleted()) manager.rollback(transaction);
        } finally {
            if (scope != null) scope.close();
            ExecutionContexts.clear();
        }
    }
}
