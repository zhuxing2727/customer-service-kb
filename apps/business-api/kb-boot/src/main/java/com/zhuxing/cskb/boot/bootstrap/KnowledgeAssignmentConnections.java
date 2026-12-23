package com.zhuxing.cskb.boot.bootstrap;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.governance.api.ModelGovernance;
import com.zhuxing.cskb.ingestion.api.IngestionArtifacts;
import com.zhuxing.cskb.ingestion.api.MigrationCoordinator;
import com.zhuxing.cskb.knowledge.application.gateway.KnowledgeAssignmentGateway;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

@Configuration
@ConditionalOnProperty(
        name = {"CSKB_AUTH_ENABLED", "CSKB_BACKEND_ENABLED"},
        havingValue = "true")
public class KnowledgeAssignmentConnections {
    @Bean
    DeploymentEmbeddingTargets deploymentEmbeddingTargets(
            Environment env,
            ObjectMapper json,
            ModelGovernance governance,
            ObjectProvider<MigrationCoordinator> migrations) {
        return new DeploymentEmbeddingTargets(env, json, governance, migrations);
    }

    @Bean
    KnowledgeAssignmentGateway knowledgeAssignmentGateway(
            ObjectProvider<IngestionArtifacts> artifacts, DeploymentEmbeddingTargets targets) {
        return new KnowledgeAssignmentGateway() {
            public String requireAttemptSource(
                    ExecutionContext context,
                    ResourceId jobId,
                    ResourceId documentId,
                    ResourceId versionId,
                    ResourceId fileObjectId,
                    String jobType,
                    int attempt,
                    long fence) {
                return artifacts
                        .getObject()
                        .requireAttemptSource(
                                context,
                                jobId,
                                documentId,
                                versionId,
                                fileObjectId,
                                jobType,
                                attempt,
                                fence);
            }

            public List<EmbeddingTarget> requiredTargets(ExecutionContext context) {
                return targets.required(context);
            }

            public EmbeddingTarget requireTarget(
                    ExecutionContext context, String generation, ResourceId profileId) {
                return targets.require(context, generation, profileId);
            }

            public String requireRebuildArtifacts(
                    ExecutionContext context, ResourceId versionId, ResourceId manifestId) {
                return artifacts
                        .getObject()
                        .requireRebuildArtifacts(context, versionId, manifestId);
            }

            public boolean rebuildPending(
                    ExecutionContext context, ResourceId manifestId, String generation) {
                return artifacts.getObject().rebuildPending(context, manifestId, generation);
            }
        };
    }
}
