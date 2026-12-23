package com.zhuxing.cskb.boot.bootstrap;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.IdGenerator;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.governance.api.AuditEvent;
import com.zhuxing.cskb.governance.api.AuditService;
import com.zhuxing.cskb.knowledge.api.*;
import com.zhuxing.cskb.knowledge.application.gateway.*;
import com.zhuxing.cskb.knowledge.application.service.*;
import com.zhuxing.cskb.knowledge.domain.policy.PublishPolicy;
import com.zhuxing.cskb.knowledge.domain.repository.*;
import com.zhuxing.cskb.knowledge.infrastructure.pagination.DocumentCursors;
import com.zhuxing.cskb.knowledge.infrastructure.persistence.mapper.*;
import com.zhuxing.cskb.knowledge.infrastructure.persistence.repository.*;
import com.zhuxing.cskb.knowledge.infrastructure.storage.ImmutableManifestValidator;
import com.zhuxing.cskb.platform.api.CursorCodec;
import com.zhuxing.cskb.platform.api.IdempotencyExecutor;
import com.zhuxing.cskb.platform.api.ObjectStorage;
import com.zhuxing.cskb.platform.infrastructure.context.ExecutionContexts;
import java.io.ByteArrayInputStream;
import java.time.Clock;
import java.util.function.Supplier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConditionalOnProperty(
        name = {"CSKB_AUTH_ENABLED", "CSKB_BACKEND_ENABLED"},
        havingValue = "true")
public class DocumentConfiguration {
    @Bean
    KnowledgeControlRepository knowledgeControlRepository(KnowledgeControlMapper mapper) {
        return new MybatisKnowledgeControlRepository(mapper);
    }

    @Bean
    IngestionResources ingestionResources(
            DocumentRepository documents,
            KnowledgeControlRepository control,
            ManifestRepository manifests,
            EvidenceAuthorization authorization,
            KnowledgeAssignmentGateway assignments,
            IdGenerator ids,
            ObjectMapper json,
            ManifestJobGateway jobs,
            KbMembershipRepository memberships) {
        return new IngestionResourcesApplicationService(
                documents,
                control,
                manifests,
                authorization,
                assignments,
                ids,
                json,
                jobs,
                memberships);
    }

    @Bean
    MigrationResources migrationResources(
            KnowledgeControlRepository control,
            KnowledgeAssignmentGateway assignments,
            KnowledgeMigrationEvaluation evaluation,
            ObjectMapper json) {
        return new MigrationResourcesApplicationService(control, assignments, evaluation, json);
    }

    @Bean
    DocumentRepository documentRepository(
            DocumentMapper documents, DocumentVersionMapper versions, DocumentChunkMapper chunks) {
        return new MybatisDocumentRepository(documents, versions, chunks);
    }

    @Bean
    ManifestRepository manifestRepository(
            DocumentManifestMapper manifests,
            DocumentChunkMapper chunks,
            DocumentVersionMapper versions) {
        return new MybatisManifestRepository(manifests, chunks, versions);
    }

    @Bean
    IndexBuildRepository indexBuildRepository(IndexBuildMapper mapper) {
        return new MybatisIndexBuildRepository(mapper);
    }

    @Bean
    KnowledgeDeletionRepository knowledgeDeletionRepository(
            KnowledgeDeletionMapper mapper, ObjectMapper json) {
        return new MybatisKnowledgeDeletionRepository(mapper, json);
    }

    @Bean
    DocumentCursorGateway documentCursors(CursorCodec cursors) {
        return new DocumentCursors(cursors);
    }

    @Bean
    PublishPolicy publishPolicy() {
        return new PublishPolicy();
    }

    @Bean
    ManifestObjectReader manifestObjectReader(ObjectStorage storage) {
        return (tenantId, key) -> {
            if (!ExecutionContexts.requireTenant().tenantId().equals(tenantId)
                    || key == null
                    || !key.startsWith("artifacts/" + tenantId.value() + "/")
                    || key.length() > 512
                    || !key.matches("[A-Za-z0-9._/-]+"))
                throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
            for (String segment : key.split("/", -1))
                if (segment.isBlank() || segment.equals(".") || segment.equals(".."))
                    throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
            return new ByteArrayInputStream(
                    storage.read(key, null, ImmutableManifestValidator.NORMALIZED_LIMIT));
        };
    }

    @Bean
    ManifestValidationGateway manifestValidationGateway(
            ManifestObjectReader objects, ObjectMapper json) {
        return new ImmutableManifestValidator(objects, json);
    }

    @Bean
    DocumentMutationGateway documentMutationGateway(
            IdempotencyExecutor idempotency,
            AuditService audit,
            IdGenerator ids,
            Clock clock,
            ObjectMapper json) {
        return new DocumentMutationGateway() {
            private void scope(ResourceId tenantId, ResourceId memberId) {
                var tenant = ExecutionContexts.requireTenant();
                if (!tenant.tenantId().equals(tenantId)
                        || (memberId != null && !memberId.equals(tenant.memberId())))
                    throw new IllegalStateException("DOCUMENT_EXECUTION_SCOPE_MISMATCH");
            }

            @Override
            public ResourceId publication(
                    ResourceId tenantId,
                    ResourceId memberId,
                    ResourceId documentId,
                    ResourceId versionId,
                    long expectedRowVersion,
                    String key,
                    Supplier<ResourceId> work) {
                scope(tenantId, memberId);
                record Request(String documentId, String versionId, long expectedRowVersion) {}
                var result =
                        idempotency.execute(
                                ExecutionContexts.current(),
                                "document.publish",
                                key,
                                new Request(
                                        documentId.value(), versionId.value(), expectedRowVersion),
                                () -> {
                                    ResourceId published = work.get();
                                    String summary =
                                            "{\"schemaVersion\":1,\"documentId\":\""
                                                    + documentId.value()
                                                    + "\",\"versionId\":\""
                                                    + published.value()
                                                    + "\",\"status\":\"PUBLISHED\",\"resourceType\":\"DOCUMENT\"}";
                                    return new IdempotencyExecutor.Result(
                                            "DOCUMENT", documentId, 200, summary);
                                });
                try {
                    var summary = json.readTree(result.summaryJson());
                    if (!result.resourceId().equals(documentId)
                            || !summary.path("documentId").asText().equals(documentId.value()))
                        throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
                    return new ResourceId(summary.path("versionId").asText());
                } catch (java.io.IOException error) {
                    throw new IllegalStateException("INVALID_PUBLICATION_RESOURCE_MAPPING", error);
                }
            }

            @Override
            public void changed(
                    ResourceId tenantId,
                    ResourceId memberId,
                    ResourceId resourceId,
                    String action) {
                scope(tenantId, memberId);
                audit.append(
                        new AuditEvent(
                                ids.next(),
                                ExecutionContexts.current(),
                                memberId == null
                                        ? AuditEvent.Actor.SERVICE
                                        : AuditEvent.Actor.MEMBER,
                                action,
                                action.startsWith("KB_") ? "KNOWLEDGE_BASE" : "DOCUMENT",
                                resourceId,
                                AuditEvent.Outcome.SUCCESS,
                                clock.instant()));
            }
        };
    }

    @Bean
    DocumentOperations documentOperations(
            DocumentRepository documents,
            ManifestRepository manifests,
            IndexBuildRepository builds,
            EvidenceAuthorization authorization,
            DocumentFileGateway files,
            DocumentMutationGateway mutations,
            DocumentCursorGateway cursors,
            PublishPolicy policy,
            IdGenerator ids,
            Clock clock) {
        return new DocumentApplicationService(
                documents,
                manifests,
                builds,
                authorization,
                files,
                mutations,
                cursors,
                policy,
                ids,
                clock);
    }

    @Bean
    ManifestImportTransactionService manifestImportTransactionService(
            DocumentRepository documents,
            ManifestRepository manifests,
            IndexBuildRepository builds,
            ManifestJobGateway jobs) {
        return new ManifestImportTransactionService(documents, manifests, builds, jobs);
    }

    @Bean
    ManifestImport manifestImport(
            ManifestJobGateway jobs,
            ManifestValidationGateway validator,
            ManifestImportTransactionService tx) {
        return new ManifestImportApplicationService(jobs, validator, tx);
    }

    @Bean
    BuildActivation buildActivation(
            DocumentRepository documents,
            ManifestRepository manifests,
            IndexBuildRepository builds,
            ManifestJobGateway jobs,
            ObjectMapper json) {
        return new BuildActivationApplicationService(documents, manifests, builds, jobs, json);
    }

    @Bean
    PublishedEvidence publishedEvidence(
            DocumentRepository documents,
            IndexBuildRepository builds,
            EvidenceAuthorization authorization) {
        return new PublishedEvidenceApplicationService(documents, builds, authorization);
    }

    @Bean
    KnowledgeDeletion knowledgeDeletion(
            DocumentRepository documents,
            KnowledgeDeletionRepository deletion,
            EvidenceAuthorization authorization,
            DocumentMutationGateway mutations) {
        return new KnowledgeDeletionApplicationService(
                documents, deletion, authorization, mutations);
    }
}
