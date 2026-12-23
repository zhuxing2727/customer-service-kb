package com.zhuxing.cskb.knowledge.infrastructure.persistence.repository;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.knowledge.domain.model.KnowledgeDeletionData.*;
import com.zhuxing.cskb.knowledge.domain.repository.KnowledgeDeletionRepository;
import com.zhuxing.cskb.knowledge.infrastructure.persistence.mapper.KnowledgeDeletionMapper;
import java.util.LinkedHashSet;
import java.util.List;

public final class MybatisKnowledgeDeletionRepository implements KnowledgeDeletionRepository {
    private final KnowledgeDeletionMapper mapper;
    private final ObjectMapper json;

    public MybatisKnowledgeDeletionRepository(KnowledgeDeletionMapper mapper, ObjectMapper json) {
        this.mapper = mapper;
        this.json = json;
    }

    private String tenant(ResourceId tenantId) {
        return DocumentPersistenceScope.require(tenantId);
    }

    @Override
    public Control control(ResourceId tenantId, Scope scope, ResourceId resourceId, boolean lock) {
        var row = mapper.control(tenant(tenantId), scope.name(), resourceId.value(), lock);
        return row == null
                ? null
                : new Control(
                        new ResourceId(row.kbId()),
                        row.state(),
                        row.rowVersion(),
                        row.deletionRequestId());
    }

    @Override
    public void lockKnowledgeBase(ResourceId tenantId, ResourceId kbId) {
        if (mapper.lockKnowledgeBaseAny(tenant(tenantId), kbId.value()) == null)
            throw new IllegalStateException("DELETION_RESOURCE_UNAVAILABLE");
    }

    @Override
    public Snapshot snapshot(ResourceId tenantId, Scope scope, ResourceId resourceId) {
        String t = tenant(tenantId);
        String s = scope.name();
        String id = resourceId.value();
        var control = control(tenantId, scope, resourceId, false);
        if (control == null) throw new IllegalStateException("DELETION_RESOURCE_UNAVAILABLE");
        var versions = mapper.versions(t, s, id);
        var keys = new LinkedHashSet<String>();
        for (var manifest : mapper.manifests(t, s, id)) {
            String prefix =
                    "artifacts/" + t + "/" + manifest.getVersionId() + "/" + manifest.getId() + "/";
            addKey(keys, manifest.getManifestObjectKey(), prefix);
            addKey(keys, prefix + "normalized", prefix);
            try {
                var diagnostic = json.readTree(manifest.getIndexTargetsJson());
                if (!diagnostic.path("chunkObjectKeys").isArray())
                    throw new IllegalStateException("DELETION_ARTIFACT_INVENTORY_INCOMPLETE");
                for (var key : diagnostic.get("chunkObjectKeys"))
                    addKey(keys, key.asText(), prefix + "chunks/");
            } catch (java.io.IOException error) {
                throw new IllegalStateException("DELETION_ARTIFACT_INVENTORY_INVALID", error);
            }
        }
        return new Snapshot(
                control.kbId(),
                mapper.documentIds(t, s, id).stream().map(ResourceId::new).toList(),
                versions.stream().map(v -> new ResourceId(v.getId())).toList(),
                versions.stream().map(v -> new ResourceId(v.getFileObjectId())).distinct().toList(),
                List.copyOf(keys),
                mapper.builds(t, s, id).stream()
                        .map(
                                r ->
                                        new BuildRef(
                                                new ResourceId(r.manifestId()),
                                                new ResourceId(r.indexBuildId()),
                                                r.generation(),
                                                r.physicalIndexRef()))
                        .toList());
    }

    private void addKey(LinkedHashSet<String> keys, String value, String prefix) {
        if (value == null
                || !value.startsWith(prefix)
                || value.length() <= prefix.length()
                || value.length() > 512
                || !value.matches("[A-Za-z0-9._/-]+"))
            throw new IllegalStateException("DELETION_ARTIFACT_SCOPE_MISMATCH");
        for (var part : value.split("/", -1))
            if (part.isEmpty() || part.equals(".") || part.equals(".."))
                throw new IllegalStateException("DELETION_ARTIFACT_SCOPE_MISMATCH");
        keys.add(value);
    }

    @Override
    public void block(
            ResourceId tenantId, Scope scope, ResourceId resourceId, ResourceId requestId) {
        String t = tenant(tenantId);
        String s = scope.name();
        String id = resourceId.value();
        mapper.blockDocuments(t, s, id, requestId.value());
        if (scope == Scope.KNOWLEDGE_BASE) mapper.blockKnowledgeBase(t, s, id);
        mapper.blockVersions(t, s, id);
        mapper.blockManifests(t, s, id);
        mapper.blockBuilds(t, s, id);
    }

    @Override
    public void mask(ResourceId tenantId, Scope scope, ResourceId resourceId) {
        String t = tenant(tenantId);
        String s = scope.name();
        String id = resourceId.value();
        mapper.maskChunks(t, s, id);
        mapper.maskVersions(t, s, id);
        mapper.maskDocuments(t, s, id);
        if (scope == Scope.KNOWLEDGE_BASE) mapper.maskKnowledgeBase(t, s, id);
    }

    @Override
    public boolean verifyMasked(ResourceId tenantId, Scope scope, ResourceId resourceId) {
        return mapper.residual(tenant(tenantId), scope.name(), resourceId.value()) == 0;
    }

    @Override
    public void tombstone(ResourceId tenantId, Scope scope, ResourceId resourceId) {
        String t = tenant(tenantId);
        String s = scope.name();
        String id = resourceId.value();
        mapper.tombstoneBuilds(t, s, id);
        mapper.tombstoneManifests(t, s, id);
        mapper.tombstoneVersions(t, s, id);
        mapper.tombstoneDocuments(t, s, id);
        if (scope == Scope.KNOWLEDGE_BASE) mapper.tombstoneKnowledgeBase(t, s, id);
    }
}
