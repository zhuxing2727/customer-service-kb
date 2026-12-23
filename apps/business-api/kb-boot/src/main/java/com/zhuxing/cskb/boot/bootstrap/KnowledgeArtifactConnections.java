package com.zhuxing.cskb.boot.bootstrap;

import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.ingestion.api.IngestionArtifacts;
import com.zhuxing.cskb.knowledge.api.DocumentOperations;
import com.zhuxing.cskb.knowledge.application.gateway.DocumentFileGateway;
import com.zhuxing.cskb.knowledge.application.gateway.ManifestJobGateway;
import com.zhuxing.cskb.platform.infrastructure.context.ExecutionContexts;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Resolves ingestion facts lazily so document and ingestion use cases share no bean cycle. */
@Configuration
@ConditionalOnProperty(
        name = {"CSKB_AUTH_ENABLED", "CSKB_BACKEND_ENABLED"},
        havingValue = "true")
public class KnowledgeArtifactConnections {
    private void requireTenant(ResourceId tenantId) {
        if (!ExecutionContexts.requireTenant().tenantId().equals(tenantId)) {
            throw new IllegalStateException("ARTIFACT_EXECUTION_SCOPE_MISMATCH");
        }
    }

    @Bean
    DocumentFileGateway documentFileGateway(ObjectProvider<IngestionArtifacts> artifacts) {
        return new DocumentFileGateway() {
            @Override
            public void requireVerified(
                    ResourceId tenantId,
                    ResourceId kbId,
                    ResourceId fileObjectId,
                    String sourceSha256) {
                requireTenant(tenantId);
                artifacts
                        .getObject()
                        .requireVerified(
                                ExecutionContexts.current(), kbId, fileObjectId, sourceSha256);
            }

            @Override
            public DocumentOperations.Download open(
                    ResourceId tenantId, ResourceId kbId, ResourceId fileObjectId) {
                requireTenant(tenantId);
                var content =
                        artifacts
                                .getObject()
                                .openVerified(ExecutionContexts.current(), kbId, fileObjectId);
                return new DocumentOperations.Download(
                        content.file().filename(),
                        content.file().contentType(),
                        content.file().byteLength(),
                        content.body());
            }
        };
    }

    @Bean
    ManifestJobGateway manifestJobGateway(ObjectProvider<IngestionArtifacts> artifacts) {
        return (command, forUpdate) -> {
            requireTenant(command.tenantId());
            var request =
                    new IngestionArtifacts.ValidationRequest(
                            command.kbId(),
                            command.documentId(),
                            command.versionId(),
                            command.jobId(),
                            command.manifestId(),
                            command.attempt(),
                            command.fencingToken(),
                            command.manifestObjectKey(),
                            command.manifestSha256());
            var snapshot =
                    artifacts
                            .getObject()
                            .requireValidating(ExecutionContexts.current(), request, forUpdate);
            return new ManifestJobGateway.Allocation(
                    snapshot.sourceSha256(),
                    snapshot.parserSignature(),
                    snapshot.chunkSignature(),
                    snapshot.chunkIds(),
                    snapshot.builds().stream()
                            .map(
                                    build ->
                                            new ManifestJobGateway.BuildAllocation(
                                                    build.indexBuildId(),
                                                    build.generation(),
                                                    build.embeddingSignature(),
                                                    build.dimension(),
                                                    build.physicalIndexRef(),
                                                    build.indexedChunks(),
                                                    build.checksum()))
                            .toList());
        };
    }
}
