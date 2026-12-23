package com.zhuxing.cskb.boot.bootstrap;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.common.id.IdGenerator;
import com.zhuxing.cskb.ingestion.api.*;
import com.zhuxing.cskb.ingestion.application.gateway.*;
import com.zhuxing.cskb.ingestion.application.service.*;
import com.zhuxing.cskb.ingestion.domain.repository.*;
import com.zhuxing.cskb.ingestion.infrastructure.integration.KnowledgeIngestionAdapter;
import com.zhuxing.cskb.ingestion.infrastructure.integration.KnowledgeMigrationAdapter;
import com.zhuxing.cskb.ingestion.infrastructure.integration.VerifiedDeletionEffects;
import com.zhuxing.cskb.ingestion.infrastructure.messaging.HttpDeletionLedger;
import com.zhuxing.cskb.ingestion.infrastructure.persistence.mapper.*;
import com.zhuxing.cskb.ingestion.infrastructure.persistence.repository.*;
import com.zhuxing.cskb.ingestion.infrastructure.storage.*;
import com.zhuxing.cskb.knowledge.api.*;
import com.zhuxing.cskb.platform.api.IdempotencyExecutor;
import com.zhuxing.cskb.platform.api.ObjectStorage;
import com.zhuxing.cskb.platform.api.OutboxStore;
import com.zhuxing.cskb.platform.infrastructure.storage.S3ObjectStorage;
import com.zhuxing.cskb.platform.infrastructure.storage.S3Signer;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.time.Clock;
import java.util.Map;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration
@ConditionalOnProperty(name = "CSKB_BACKEND_ENABLED", havingValue = "true")
@MapperScan("com.zhuxing.cskb.ingestion.infrastructure.persistence.mapper")
public class IngestionConfiguration {
    @Bean
    IngestionKnowledge ingestionKnowledge(
            IngestionResources resources,
            DocumentOperations documents,
            ManifestImport manifests,
            BuildActivation builds,
            IngestionJson json) {
        return new KnowledgeIngestionAdapter(resources, documents, manifests, builds, json);
    }

    @Bean
    MigrationKnowledge migrationKnowledge(MigrationResources resources) {
        return new KnowledgeMigrationAdapter(resources);
    }

    @Bean
    IngestionArtifacts ingestionArtifacts(
            FileUploadRepository files,
            IngestJobRepository jobs,
            IngestionObjectStore objects,
            IngestionJson json,
            Clock clock,
            IngestionRebuildStore rebuildStore,
            PlatformTransactionManager transactions) {
        return new IngestionArtifactsApplicationService(
                files,
                jobs,
                objects,
                json,
                clock,
                rebuildStore,
                new TransactionTemplate(transactions));
    }

    @Bean
    IngestionRebuildStore ingestionRebuildStore(
            ObjectStorage storage,
            UploadPromotionStorage promotion,
            Environment env,
            ObjectMapper json) {
        return new VerifiedRebuildArtifactStore(
                storage, promotion.storage(), env.getRequiredProperty("S3_BUCKET"), json);
    }

    @Bean
    FileUploadRepository fileUploadRepository(FileUploadMapper mapper) {
        return new MybatisFileUploadRepository(mapper);
    }

    @Bean
    IngestJobRepository ingestJobRepository(IngestJobMapper mapper) {
        return new MybatisIngestJobRepository(mapper);
    }

    @Bean
    DeletionRequestRepository deletionRequestRepository(DeletionRequestMapper mapper) {
        return new MybatisDeletionRequestRepository(mapper);
    }

    @Bean
    DeletionStepRepository deletionStepRepository(DeletionStepMapper mapper) {
        return new MybatisDeletionStepRepository(mapper);
    }

    @Bean
    EmbeddingMigrationRepository embeddingMigrationRepository(EmbeddingMigrationMapper mapper) {
        return new MybatisEmbeddingMigrationRepository(mapper);
    }

    @Bean
    IngestionJson ingestionJson(ObjectMapper json) {
        return new IngestionJson(json);
    }

    @Bean
    IngestionIdempotency ingestionIdempotency(IdempotencyExecutor executor) {
        return (context, operation, key, request, work) -> {
            var result =
                    executor.execute(
                            context,
                            operation,
                            key,
                            request,
                            () -> {
                                var r = work.get();
                                return new IdempotencyExecutor.Result(
                                        r.resourceType(),
                                        r.resourceId(),
                                        r.httpStatus(),
                                        r.summaryJson());
                            });
            return new IngestionIdempotency.Result(
                    result.resourceType(),
                    result.resourceId(),
                    result.httpStatus(),
                    result.summaryJson());
        };
    }

    @Bean
    IngestionOutbox ingestionOutbox(OutboxStore store, ObjectMapper json) {
        return (context, type, id, payload) -> {
            try {
                return store.append(
                        context,
                        type,
                        type.startsWith("document.cleanup") ? "DELETION" : "INGEST_JOB",
                        id,
                        json.readValue(payload, new TypeReference<Map<String, Object>>() {}));
            } catch (java.io.IOException e) {
                throw new IllegalArgumentException("INVALID_INGESTION_EVENT", e);
            }
        };
    }

    public record UploadPromotionStorage(ObjectStorage storage) {}

    @Bean
    UploadPromotionStorage uploadPromotionStorage(Environment env, Clock clock) {
        URI endpoint = URI.create(env.getRequiredProperty("S3_ENDPOINT_URL"));
        tls(env, endpoint);
        return new UploadPromotionStorage(
                new S3ObjectStorage(
                        new S3Signer(
                                endpoint,
                                env.getRequiredProperty("S3_BUCKET"),
                                env.getProperty("S3_REGION", "us-east-1"),
                                env.getRequiredProperty("S3_PROMOTION_ACCESS_KEY_ID"),
                                env.getRequiredProperty("S3_PROMOTION_SECRET_ACCESS_KEY"),
                                clock)));
    }

    @Bean
    IngestionObjectStore ingestionObjectStore(
            ObjectStorage storage, UploadPromotionStorage promotion, Environment env, Clock clock) {
        return new VerifiedUploadObjectStore(
                storage, promotion.storage(), env.getRequiredProperty("S3_BUCKET"), clock);
    }

    @Bean
    IngestionFacade ingestionFacade(
            FileUploadRepository files,
            IngestJobRepository jobs,
            IngestionKnowledge knowledge,
            IngestionObjectStore objects,
            IngestionIdempotency idempotency,
            IngestionOutbox outbox,
            IdGenerator ids,
            Clock clock,
            IngestionJson json,
            Environment env) {
        return new IngestionApplicationService(
                files,
                jobs,
                knowledge,
                objects,
                idempotency,
                outbox,
                ids,
                clock,
                json,
                env.getRequiredProperty("S3_BUCKET"));
    }

    @Bean
    IngestionWorkerControl ingestionWorkerControl(
            IngestJobRepository jobs,
            IngestionKnowledge knowledge,
            IngestionOutbox outbox,
            IdGenerator ids,
            Clock clock,
            IngestionJson json,
            IngestionObjectStore objects) {
        return new IngestionWorkerApplicationService(
                jobs, knowledge, outbox, ids, clock, json, objects);
    }

    @Bean
    IngestionResultHandler ingestionResultHandler(
            IngestJobRepository jobs,
            IngestionKnowledge knowledge,
            IngestionWorkerControl workers,
            IngestionOutbox outbox,
            IngestionJson json,
            Clock clock,
            PlatformTransactionManager transactions,
            IngestionArtifacts artifacts) {
        return new IngestionResultApplicationService(
                jobs,
                knowledge,
                workers,
                outbox,
                json,
                clock,
                new TransactionTemplate(transactions),
                artifacts);
    }

    @Bean
    DeletionCopyStore deletionCopyStore(
            DeletionStorageSigning signing, ObjectMapper json, Environment env) {
        URI endpoint =
                URI.create(
                        env.getProperty(
                                "DELETION_OPENSEARCH_URL",
                                env.getRequiredProperty("OPENSEARCH_URL")));
        tls(env, endpoint);
        return new HttpDeletionCopyStore(
                signing,
                endpoint,
                "kb_chunks_",
                env.getProperty(
                        "DELETION_OPENSEARCH_USERNAME",
                        env.getProperty("SEARCH_USERNAME", "admin")),
                env.getProperty(
                        "DELETION_OPENSEARCH_PASSWORD", env.getProperty("SEARCH_ADMIN_PASSWORD")),
                json,
                searchTls(env));
    }

    @Bean
    DeletionLedger deletionLedger(ObjectMapper json, Environment env) {
        URI endpoint = URI.create(env.getRequiredProperty("DELETION_LEDGER_URL"));
        tls(env, endpoint);
        return new HttpDeletionLedger(
                endpoint, env.getRequiredProperty("DELETION_LEDGER_TOKEN"), json);
    }

    @Bean
    DeletionEffects deletionEffects(
            DeletionBusinessData business,
            DeletionCopyStore copies,
            DeletionLedger ledger,
            ObjectMapper json,
            Clock clock) {
        return new VerifiedDeletionEffects(business, copies, ledger, json, clock);
    }

    @Bean
    DeletionCoordinator deletionCoordinator(
            DeletionRequestRepository requests,
            DeletionStepRepository steps,
            IngestJobRepository jobs,
            FileUploadRepository files,
            DeletionEffects effects,
            IngestionKnowledge knowledge,
            IngestionIdempotency idempotency,
            IngestionOutbox outbox,
            IdGenerator ids,
            Clock clock,
            IngestionJson json,
            PlatformTransactionManager transactions) {
        return new DeletionApplicationService(
                requests,
                steps,
                jobs,
                files,
                effects,
                knowledge,
                idempotency,
                outbox,
                ids,
                clock,
                json,
                new TransactionTemplate(transactions));
    }

    @Bean
    MigrationCoordinator migrationCoordinator(
            EmbeddingMigrationRepository migrations,
            IngestJobRepository jobs,
            MigrationKnowledge knowledge,
            IngestionKnowledge ingestion,
            IngestionIdempotency idempotency,
            IngestionOutbox outbox,
            IdGenerator ids,
            Clock clock,
            IngestionJson json,
            PlatformTransactionManager transactions) {
        return new MigrationApplicationService(
                migrations,
                jobs,
                knowledge,
                ingestion,
                idempotency,
                outbox,
                ids,
                clock,
                json,
                new TransactionTemplate(transactions));
    }

    private static void tls(Environment env, URI uri) {
        if (java.util.List.of("production", "staging").contains(env.getProperty("APP_ENV", "local"))
                && !"https".equals(uri.getScheme()))
            throw new IllegalArgumentException("DELETION_ENDPOINT_TLS_REQUIRED");
    }

    private static SSLContext searchTls(Environment env) {
        String ca = env.getProperty("OPENSEARCH_CA_CERT", "");
        if (ca.isBlank()) return null; // Default JDK trust, including javax.net.ssl.trustStore.
        try {
            var store = KeyStore.getInstance(KeyStore.getDefaultType());
            store.load(null, null);
            try (var input = Files.newInputStream(Path.of(ca))) {
                int i = 0;
                for (var certificate :
                        CertificateFactory.getInstance("X.509").generateCertificates(input))
                    store.setCertificateEntry("search-ca-" + i++, certificate);
            }
            var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            trust.init(store);
            var context = SSLContext.getInstance("TLS");
            context.init(null, trust.getTrustManagers(), null);
            return context;
        } catch (Exception e) {
            throw new IllegalArgumentException("INVALID_OPENSEARCH_CA_CERT", e);
        }
    }
}
