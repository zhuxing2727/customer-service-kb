package com.zhuxing.cskb.boot.bootstrap;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.aiclient.infrastructure.http.InternalAiClient;
import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.id.*;
import com.zhuxing.cskb.common.pagination.*;
import com.zhuxing.cskb.conversation.api.*;
import com.zhuxing.cskb.conversation.application.gateway.*;
import com.zhuxing.cskb.conversation.application.service.*;
import com.zhuxing.cskb.conversation.domain.policy.*;
import com.zhuxing.cskb.conversation.domain.repository.*;
import com.zhuxing.cskb.conversation.infrastructure.integration.GovernanceConversationExecution;
import com.zhuxing.cskb.conversation.infrastructure.integration.KnowledgeConversationEvidence;
import com.zhuxing.cskb.conversation.infrastructure.persistence.mapper.*;
import com.zhuxing.cskb.conversation.infrastructure.persistence.repository.*;
import com.zhuxing.cskb.governance.api.*;
import com.zhuxing.cskb.identity.api.TenantAdministration;
import com.zhuxing.cskb.ingestion.api.DeletionCoordinator;
import com.zhuxing.cskb.knowledge.api.*;
import com.zhuxing.cskb.platform.api.*;
import java.net.URI;
import java.time.*;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.*;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration
@ConditionalOnProperty(
        name = {"CSKB_AUTH_ENABLED", "CSKB_BACKEND_ENABLED"},
        havingValue = "true")
@MapperScan("com.zhuxing.cskb.conversation.infrastructure.persistence.mapper")
public class ConversationConfiguration {
    @Bean
    ConversationKnowledgeGateway conversationKnowledge(
            PublishedEvidence evidence,
            DocumentOperations documents,
            KnowledgeBaseFacade knowledgeBases,
            TenantAdministration members,
            GovernanceConversationExecution models) {
        return new KnowledgeConversationEvidence(
                evidence, documents, knowledgeBases, members, models);
    }

    @Bean
    ConversationDeletionGateway conversationDeletions(
            ObjectProvider<DeletionCoordinator> coordinator) {
        return (context, session) ->
                coordinator
                        .getObject()
                        .request(
                                context,
                                "chat.delete:" + session.value(),
                                new DeletionCoordinator.Delete("CHAT", session, "USER_REQUESTED"))
                        .deleteRequestId();
    }

    @Bean
    ConversationRepository conversationRepository(
            ChatSessionMapper sessions,
            ChatTurnMapper turns,
            ChatMessageMapper messages,
            TurnSourceMapper sources,
            MessageCitationMapper citations,
            MessageFeedbackMapper feedback,
            ObjectMapper json,
            IdGenerator ids,
            Clock clock) {
        return new MybatisConversationRepository(
                sessions, turns, messages, sources, citations, feedback, json, ids, clock);
    }

    @Bean
    TurnExecutionRepository turnExecutionRepository(ChatTurnMapper turns, ObjectMapper json) {
        return new MybatisTurnExecutionRepository(turns, json);
    }

    @Bean(destroyMethod = "close")
    GovernanceConversationExecution conversationExecutionGateway(
            ModelGovernance models,
            ModelCallService calls,
            ConcurrencyLeaseService leases,
            TurnExecutionRepository states,
            Environment env,
            ObjectMapper json) {
        return new GovernanceConversationExecution(
                models,
                calls,
                leases,
                states,
                env.getProperty("CSKB_APPROVED_MODEL_CATALOG", "[]"),
                env.getProperty("CSKB_INSTANCE_ID", "conversation-" + java.util.UUID.randomUUID()),
                json);
    }

    @Bean
    ConversationIdempotencyGateway conversationIdempotency(
            IdempotencyExecutor executor, ObjectMapper json) {
        return new com.zhuxing.cskb.conversation.infrastructure.integration
                .PlatformConversationIdempotency(executor, json);
    }

    @Bean
    ConversationCursorGateway conversationCursors(CursorCodec codec, Clock clock) {
        return new ConversationCursorGateway() {
            private CursorScope scope(ExecutionContext c, String route) {
                return new CursorScope(
                        c.tenant(), EvidencePolicy.hash(route + "|created_at,id|asc"));
            }

            @Override
            public CursorWindow decode(ExecutionContext c, String route, String token) {
                if (token != null) return codec.decode(scope(c, route), token);
                return new CursorWindow(
                        new CursorPosition(Instant.EPOCH, new ResourceId("1")),
                        new CursorPosition(
                                clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MILLIS),
                                new ResourceId("18446744073709551615")));
            }

            @Override
            public String encode(
                    ExecutionContext c,
                    String route,
                    CursorWindow previous,
                    Instant time,
                    ResourceId id) {
                return codec.encode(
                        scope(c, route),
                        new CursorWindow(new CursorPosition(time, id), previous.upperBound()));
            }
        };
    }

    @Bean(destroyMethod = "close")
    InternalAiClient conversationAiClient(
            Environment environment, ObjectMapper json, ServiceTokens tokens, Clock clock) {
        return new InternalAiClient(
                URI.create(environment.getProperty("CSKB_AI_BASE_URL", "http://127.0.0.1:8001")),
                json,
                tokens,
                clock,
                java.util.Set.of("local", "test")
                                .contains(environment.getProperty("APP_ENV", "local"))
                        && environment.getProperty("ALLOW_LOCAL_AI_HTTP", Boolean.class, false));
    }

    @Bean
    TerminalReleasePolicy conversationTerminalReleasePolicy() {
        return new TerminalReleasePolicy();
    }

    @Bean
    ConversationApplicationService conversationApplication(
            ConversationRepository repository,
            ConversationKnowledgeGateway knowledge,
            ConversationExecutionGateway execution,
            ConversationIdempotencyGateway idempotency,
            ConversationDeletionGateway deletions,
            ConversationCursorGateway cursors,
            InternalAiClient ai,
            PlatformTransactionManager manager,
            TerminalReleasePolicy releasePolicy,
            IdGenerator ids,
            Clock clock,
            ConversationTelemetry telemetry) {
        return new ConversationApplicationService(
                repository,
                knowledge,
                execution,
                idempotency,
                deletions,
                cursors,
                ai,
                ai,
                new TransactionTemplate(manager),
                releasePolicy,
                ids,
                clock,
                telemetry);
    }

    @Bean
    ConversationRetentionRepository conversationRetentionRepository(
            ConversationRetentionMapper mapper, ConversationRepository repository) {
        return new MybatisConversationRetentionRepository(mapper, repository);
    }

    @Bean
    ConversationRetention conversationRetention(
            ConversationRetentionRepository repository,
            ConversationApplicationService conversations,
            PlatformTransactionManager manager) {
        return new ConversationRetentionApplicationService(
                repository, conversations, new TransactionTemplate(manager));
    }
}
