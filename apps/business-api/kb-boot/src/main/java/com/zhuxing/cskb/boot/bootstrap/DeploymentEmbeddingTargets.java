package com.zhuxing.cskb.boot.bootstrap;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.governance.api.ModelGovernance;
import com.zhuxing.cskb.ingestion.api.MigrationCoordinator;
import com.zhuxing.cskb.knowledge.application.gateway.KnowledgeAssignmentGateway.EmbeddingTarget;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;

/** Server deployment metadata resolves generations; governance rechecks every active profile. */
public final class DeploymentEmbeddingTargets {
    private final JsonNode generations;
    private final JsonNode approvals;
    private final ModelGovernance governance;
    private final ObjectProvider<MigrationCoordinator> migrations;

    public DeploymentEmbeddingTargets(
            Environment env,
            ObjectMapper json,
            ModelGovernance governance,
            ObjectProvider<MigrationCoordinator> migrations) {
        this.governance = governance;
        this.migrations = migrations;
        try {
            Path path = Path.of(env.getRequiredProperty("SEARCH_GENERATIONS_FILE"));
            if (!Files.isRegularFile(path) || Files.size(path) > 262144)
                throw new IllegalArgumentException();
            generations = json.readTree(Files.readAllBytes(path));
            String catalog = env.getRequiredProperty("CSKB_APPROVED_MODEL_CATALOG");
            if (catalog.length() > 262144) throw new IllegalArgumentException();
            approvals = json.readTree(catalog);
            if (!generations.isObject() || !approvals.isArray())
                throw new IllegalArgumentException();
        } catch (Exception error) {
            throw new IllegalArgumentException("INVALID_DEPLOYMENT_EMBEDDING_TARGETS");
        }
    }

    public List<EmbeddingTarget> required(ExecutionContext context) {
        List<EmbeddingTarget> result = new ArrayList<>();
        for (String generation : migrations.getObject().requiredGenerations(context)) {
            var approved = matching(context, generation, null);
            result.add(
                    require(
                            context,
                            generation,
                            new ResourceId(approved.path("profileId").asText())));
        }
        return List.copyOf(result);
    }

    public EmbeddingTarget require(
            ExecutionContext context, String generation, ResourceId profileId) {
        var approved = matching(context, generation, profileId);
        var profile = governance.requireEmbeddingProfile(context.tenant(), profileId);
        if (profile.profileRevision() != approved.path("revision").asInt()
                || !profile.configSignature().equals(approved.path("configSignature").asText())
                || profile.embeddingDimension() == null
                || profile.embeddingDimension()
                        != generations.path(generation).path("dimension").asInt()) {
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        }
        return new EmbeddingTarget(
                generation,
                profileId,
                profile.profileRevision(),
                profile.configSignature(),
                profile.embeddingDimension());
    }

    private JsonNode matching(ExecutionContext context, String generation, ResourceId profileId) {
        if (generation == null
                || !generation.matches("[A-Za-z0-9_-]{1,64}")
                || !generations.has(generation))
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        var definition = generations.path(generation);
        JsonNode found = null;
        for (var row : approvals) {
            if (context.tenant().tenantId().value().equals(row.path("tenantId").asText())
                    && "EMBEDDING".equals(row.path("modelType").asText())
                    && definition
                            .path("embeddingSignature")
                            .asText()
                            .equals(row.path("configSignature").asText())
                    && definition.path("dimension").asInt() > 0
                    && definition.path("dimension").asInt() == row.path("dimension").asInt()
                    && (profileId == null
                            || profileId.value().equals(row.path("profileId").asText()))) {
                if (found != null) throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
                found = row;
            }
        }
        if (found == null) throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        return found;
    }
}
