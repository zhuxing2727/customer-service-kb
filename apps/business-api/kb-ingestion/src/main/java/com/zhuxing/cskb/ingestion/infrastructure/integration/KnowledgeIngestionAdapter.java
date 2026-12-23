package com.zhuxing.cskb.ingestion.infrastructure.integration;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.ingestion.application.gateway.IngestionKnowledge;
import com.zhuxing.cskb.ingestion.application.service.IngestionJson;
import com.zhuxing.cskb.knowledge.api.BuildActivation;
import com.zhuxing.cskb.knowledge.api.DocumentOperations;
import com.zhuxing.cskb.knowledge.api.IngestionResources;
import com.zhuxing.cskb.knowledge.api.ManifestImport;
import com.zhuxing.cskb.platform.infrastructure.context.ExecutionContexts;
import java.util.ArrayList;
import java.util.List;

/**
 * Uses public knowledge control/import/activation APIs and preserves their transaction boundaries.
 */
public final class KnowledgeIngestionAdapter implements IngestionKnowledge {
    private final IngestionResources resources;
    private final DocumentOperations documents;
    private final ManifestImport manifests;
    private final BuildActivation builds;
    private final IngestionJson json;

    public KnowledgeIngestionAdapter(
            IngestionResources resources,
            DocumentOperations documents,
            ManifestImport manifests,
            BuildActivation builds,
            IngestionJson json) {
        this.resources = resources;
        this.documents = documents;
        this.manifests = manifests;
        this.builds = builds;
        this.json = json;
    }

    public void lockTenant(ExecutionContext c) {
        resources.lockTenant(c);
    }

    public void lockEditor(ExecutionContext c, ResourceId kb) {
        resources.lockEditor(c, kb);
    }

    public void lockJobResource(ExecutionContext c, ResourceId document) {
        resources.lockJobResource(c, document);
    }

    public void requireCurrentJob(
            TenantContext c, ResourceId document, ResourceId version, ResourceId job) {
        var current = ExecutionContexts.current();
        if (current == null
                || current.tenant() == null
                || !current.tenant().tenantId().equals(c.tenantId())) {
            throw new IllegalStateException(
                    "INGESTION_CONTEXT_MISMATCH current="
                            + (current == null ? "null" : current.tenant())
                            + " supplied="
                            + c);
        }
        resources.requireCurrentJob(current, document, version, job);
    }

    public Version createVersion(
            ExecutionContext c,
            ResourceId kb,
            ResourceId file,
            String title,
            ResourceId document,
            ResourceId job,
            String sha) {
        var created =
                documents.registerUploadedVersion(
                        new DocumentOperations.RegisterUpload(
                                c.tenant().tenantId(),
                                c.tenant().memberId(),
                                kb,
                                file,
                                document,
                                title,
                                sha,
                                "parser-v1",
                                "chunk-v1"));
        return new Version(
                created.documentId(),
                created.versionId(),
                json.write(
                        json.fresh()
                                .put("parserSignature", "parser-v1")
                                .put("chunkSignature", "chunk-v1")));
    }

    public void setCurrentJob(
            ExecutionContext c, ResourceId document, ResourceId version, ResourceId job) {
        documents.attachCurrentJob(c.tenant().tenantId(), document, version, job);
    }

    public String prepareAttempt(
            ExecutionContext c,
            ResourceId job,
            ResourceId version,
            String type,
            int attempt,
            long fence,
            String previous) {
        return resources.prepareAttempt(c, job, version, type, attempt, fence, previous);
    }

    public List<ResourceId> existingChunkIds(ExecutionContext c, ResourceId manifest) {
        return resources.existingChunkIds(c, manifest);
    }

    public void validateCompletion(
            ExecutionContext c, ResourceId job, int attempt, long fence, String result) {
        var value = json.object(result);
        if (!"INGEST".equals(value.path("jobType").asText())) {
            resources.validateRebuildCompletion(c, job, attempt, fence, result);
            return;
        }
        manifests.importManifest(
                new ManifestImport.Command(
                        c.tenant().tenantId(),
                        new ResourceId(value.path("kbId").asText()),
                        new ResourceId(value.path("documentId").asText()),
                        new ResourceId(value.path("versionId").asText()),
                        job,
                        new ResourceId(value.path("manifestId").asText()),
                        attempt,
                        fence,
                        value.path("manifestObject").path("objectKey").asText(),
                        value.path("manifestSha256").asText()));
    }

    public void acceptCompletion(
            ExecutionContext c, ResourceId job, int attempt, long fence, String result) {
        var value = json.object(result);
        List<ResourceId> ids = new ArrayList<>();
        value.path("readyIndexBuilds")
                .forEach(n -> ids.add(new ResourceId(n.path("indexBuildId").asText())));
        builds.activate(
                new BuildActivation.Command(
                        c.tenant().tenantId(),
                        new ResourceId(value.path("kbId").asText()),
                        new ResourceId(value.path("documentId").asText()),
                        new ResourceId(value.path("versionId").asText()),
                        new ResourceId(value.path("manifestId").asText()),
                        job,
                        attempt,
                        fence,
                        ids,
                        !"INGEST".equals(value.path("jobType").asText())));
    }
}
