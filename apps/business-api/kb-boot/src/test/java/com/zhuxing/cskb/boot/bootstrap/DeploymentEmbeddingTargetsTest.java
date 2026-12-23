package com.zhuxing.cskb.boot.bootstrap;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.common.context.*;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.governance.api.ModelGovernance;
import com.zhuxing.cskb.ingestion.api.MigrationCoordinator;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.env.MockEnvironment;

class DeploymentEmbeddingTargetsTest {
    @TempDir Path directory;

    private ExecutionContext context(String tenant) {
        return new ExecutionContext(
                new RequestContext(
                        "embedding-test",
                        "a".repeat(32),
                        "b".repeat(16),
                        RequestContext.Origin.JOB),
                new TenantContext(new ResourceId(tenant), null));
    }

    @Test
    @SuppressWarnings("unchecked")
    void currentAndTargetResolveOnlyToApprovedTenantProfiles() throws Exception {
        var file = directory.resolve("generations.json");
        var signature = "a".repeat(64);
        Files.writeString(
                file,
                "{\"g1\":{\"embeddingSignature\":\""
                        + signature
                        + "\",\"dimension\":3},\"g2\":{\"embeddingSignature\":\""
                        + signature
                        + "\",\"dimension\":3}}");
        var env =
                new MockEnvironment()
                        .withProperty("SEARCH_GENERATIONS_FILE", file.toString())
                        .withProperty(
                                "CSKB_APPROVED_MODEL_CATALOG",
                                "[{\"tenantId\":\"1000\",\"profileId\":\"9401\",\"modelType\":\"EMBEDDING\",\"revision\":2,\"configSignature\":\""
                                        + signature
                                        + "\",\"dimension\":3}]");
        var governance = mock(ModelGovernance.class);
        var migrations = mock(MigrationCoordinator.class);
        ObjectProvider<MigrationCoordinator> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(migrations);
        var context = context("1000");
        var profileId = new ResourceId("9401");
        var profile =
                new ModelGovernance.Profile(
                        profileId,
                        "embedding",
                        "EMBEDDING",
                        "test",
                        "test",
                        2,
                        1000,
                        null,
                        3,
                        signature);
        when(governance.requireEmbeddingProfile(context.tenant(), profileId)).thenReturn(profile);
        when(migrations.requiredGenerations(context)).thenReturn(List.of("g1", "g2"));
        var targets = new DeploymentEmbeddingTargets(env, new ObjectMapper(), governance, provider);
        assertEquals(
                List.of("g1", "g2"),
                targets.required(context).stream().map(target -> target.generation()).toList());
        assertThrows(
                BusinessException.class, () -> targets.require(context("2000"), "g1", profileId));
        assertThrows(
                BusinessException.class,
                () -> targets.require(context, "g1", new ResourceId("9402")));
        assertThrows(BusinessException.class, () -> targets.require(context, "unknown", profileId));
        when(governance.requireEmbeddingProfile(context.tenant(), profileId))
                .thenReturn(
                        new ModelGovernance.Profile(
                                profileId,
                                "changed",
                                "EMBEDDING",
                                "test",
                                "test",
                                3,
                                1000,
                                null,
                                3,
                                signature));
        assertThrows(BusinessException.class, () -> targets.require(context, "g2", profileId));
    }
}
