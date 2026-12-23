package com.zhuxing.cskb.knowledge.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.IdGenerator;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.knowledge.api.IngestionResources;
import com.zhuxing.cskb.knowledge.api.KbCapability;
import com.zhuxing.cskb.knowledge.api.ManifestImport;
import com.zhuxing.cskb.knowledge.application.gateway.EvidenceAuthorization;
import com.zhuxing.cskb.knowledge.application.gateway.KnowledgeAssignmentGateway;
import com.zhuxing.cskb.knowledge.application.gateway.ManifestJobGateway;
import com.zhuxing.cskb.knowledge.domain.repository.DocumentRepository;
import com.zhuxing.cskb.knowledge.domain.repository.KbMembershipRepository;
import com.zhuxing.cskb.knowledge.domain.repository.KnowledgeControlRepository;
import com.zhuxing.cskb.knowledge.domain.repository.ManifestRepository;
import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** All assignment facts are durable, scoped and read without network while locks are held. */
@Transactional(propagation = Propagation.MANDATORY)
public class IngestionResourcesApplicationService implements IngestionResources {
    private final DocumentRepository documents;
    private final KnowledgeControlRepository control;
    private final ManifestRepository manifests;
    private final EvidenceAuthorization authorization;
    private final KnowledgeAssignmentGateway assignments;
    private final IdGenerator ids;
    private final ObjectMapper json;
    private final ManifestJobGateway jobs;
    private final KbMembershipRepository memberships;

    public IngestionResourcesApplicationService(
            DocumentRepository documents,
            KnowledgeControlRepository control,
            ManifestRepository manifests,
            EvidenceAuthorization authorization,
            KnowledgeAssignmentGateway assignments,
            IdGenerator ids,
            ObjectMapper json,
            ManifestJobGateway jobs,
            KbMembershipRepository memberships) {
        this.documents = documents;
        this.control = control;
        this.manifests = manifests;
        this.authorization = authorization;
        this.assignments = assignments;
        this.ids = ids;
        this.json = json;
        this.jobs = jobs;
        this.memberships = memberships;
    }

    public void lockTenant(ExecutionContext context) {
        var tenant = documents.tenant(context.tenant().tenantId(), true);
        if (tenant.frozen()) throw new BusinessException(ErrorCode.MIGRATION_FROZEN);
    }

    public void lockEditor(ExecutionContext context, ResourceId kbId) {
        lockTenant(context);
        documents.lockKnowledgeBase(context.tenant().tenantId(), kbId);
        authorization.requireKbRole(
                context.tenant().tenantId(), context.tenant().memberId(), kbId, KbCapability.EDIT);
    }

    public void lockJobResource(ExecutionContext context, ResourceId documentId) {
        lockTenant(context);
        var tenantId = context.tenant().tenantId();
        var first = documents.document(tenantId, documentId, false);
        require(first != null);
        documents.lockKnowledgeBase(tenantId, first.kbId());
        var locked = documents.document(tenantId, documentId, true);
        require(locked != null && !List.of("DELETING", "DELETED").contains(locked.state()));
        if (context.tenant().memberId() != null)
            authorization.requireKbRole(
                    tenantId, context.tenant().memberId(), locked.kbId(), KbCapability.EDIT);
    }

    @Override
    public void requireCurrentJob(
            ExecutionContext context,
            ResourceId documentId,
            ResourceId versionId,
            ResourceId jobId) {
        require(
                context != null
                        && context.tenant() != null
                        && documentId != null
                        && versionId != null
                        && jobId != null);
        lockTenant(context);
        var tenantId = context.tenant().tenantId();
        var memberId = context.tenant().memberId();
        var observed = documents.document(tenantId, documentId, false);
        require(observed != null);
        documents.lockKnowledgeBase(tenantId, observed.kbId());
        if (memberId != null) {
            if (!memberships.lockActiveMember(tenantId, memberId))
                throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
            authorization.requireKbRole(tenantId, memberId, observed.kbId(), KbCapability.EDIT);
        }
        var document = documents.document(tenantId, documentId, true);
        require(
                document != null
                        && document.kbId().equals(observed.kbId())
                        && !List.of("DELETING", "DELETED").contains(document.state()));
        var version = documents.version(tenantId, documentId, versionId, true);
        require(
                version != null
                        && documentId.equals(version.documentId())
                        && jobId.equals(version.currentJobId())
                        && !List.of("DELETING", "DELETED").contains(version.processingStatus()));
    }

    public String prepareAttempt(
            ExecutionContext context,
            ResourceId jobId,
            ResourceId versionId,
            String jobType,
            int attempt,
            long fence,
            String previousSnapshotJson) {
        require(
                jobId != null
                        && versionId != null
                        && attempt > 0
                        && fence > 0
                        && List.of("INGEST", "REEMBED", "REINDEX").contains(jobType));
        var tenantId = context.tenant().tenantId();
        lockTenant(context);
        var row = control.version(tenantId, versionId);
        require(row != null);
        lockJobResource(context, row.documentId());
        var version = documents.version(tenantId, row.documentId(), versionId, true);
        require(version != null);
        var doc = documents.document(tenantId, row.documentId(), false);
        var state = documents.tenant(tenantId, false);
        ObjectNode snapshot = object(previousSnapshotJson);
        snapshot.put("schemaVersion", 1)
                .put("tenantId", tenantId.value())
                .put("kbId", doc.kbId().value())
                .put("documentId", doc.id().value())
                .put("versionId", versionId.value())
                .put("jobId", jobId.value())
                .put("jobType", jobType)
                .put("attempt", attempt)
                .put("fencingToken", fence)
                .put("parserSignature", version.parserProfile())
                .put("chunkSignature", version.chunkProfile())
                .put("sourceSha256", version.sourceSha256());
        // This port verifies the job's durable scope/attempt/fence and the VERIFIED file reference.
        var source =
                object(
                        assignments.requireAttemptSource(
                                context,
                                jobId,
                                doc.id(),
                                versionId,
                                version.fileObjectId(),
                                jobType,
                                attempt,
                                fence));
        ResourceId manifestId;
        if (jobType.equals("INGEST")) {
            require(source.path("sha256").asText().equals(version.sourceSha256()));
            manifestId = ids.next();
            snapshot.set("source", source);
            snapshot.remove(
                    List.of(
                            "chunkIds",
                            "chunkArtifact",
                            "existingManifestObject",
                            "existingManifestSource"));
        } else {
            manifestId = version.activeManifestId();
            require(manifestId != null);
            var manifest = manifests.find(tenantId, manifestId, true);
            require(
                    manifest != null
                            && manifest.status().equals("ACTIVE")
                            && manifest.versionId().equals(versionId)
                            && manifest.chunkCount() == manifest.importedChunkCount());
            var references =
                    object(assignments.requireRebuildArtifacts(context, versionId, manifestId));
            for (String field :
                    List.of(
                            "source",
                            "chunkArtifact",
                            "existingManifestObject",
                            "existingManifestSource")) {
                require(references.path(field).isObject());
                snapshot.set(field, references.get(field));
            }
            var chunks = snapshot.putArray("chunkIds");
            control.chunkIds(tenantId, manifestId).forEach(id -> chunks.add(id.value()));
            require(chunks.size() == manifest.chunkCount());
        }
        String prefix =
                "artifacts/"
                        + tenantId.value()
                        + "/"
                        + versionId.value()
                        + "/"
                        + manifestId.value()
                        + "/";
        snapshot.put("manifestId", manifestId.value()).put("artifactsWriteScope", prefix);
        var targets = assignments.requiredTargets(context);
        require(!targets.isEmpty() && targets.size() <= 2);
        var seen = new HashSet<String>();
        var allocations = snapshot.putArray("indexBuildAllocations");
        String desired = snapshot.path("desiredGeneration").asText(null);
        for (var target : targets) {
            require(
                    target.profileId() != null
                            && target.profileRevision() > 0
                            && target.dimension() > 0
                            && target.signature() != null
                            && target.signature().matches("[a-f0-9]{64}")
                            && seen.add(target.generation())
                            && (target.generation().equals(state.generation())
                                    || target.generation().equals(state.targetGeneration())));
            if (desired != null && !desired.equals(target.generation())) continue;
            var buildId = ids.next();
            allocations
                    .addObject()
                    .put("generation", target.generation())
                    .put("indexBuildId", buildId.value())
                    .put("modelProfileId", target.profileId().value())
                    .put("profileRevision", target.profileRevision())
                    .put("embeddingSignature", target.signature())
                    .put("dimension", target.dimension())
                    .put("physicalIndexRef", "cskb-" + tenantId.value() + "-" + buildId.value());
        }
        require(!allocations.isEmpty());
        if (jobType.equals("INGEST"))
            require(
                    seen.contains(state.generation())
                            && (state.targetGeneration() == null
                                    || seen.contains(state.targetGeneration()))
                            && desired == null);
        return snapshot.toString();
    }

    public List<ResourceId> existingChunkIds(ExecutionContext context, ResourceId manifestId) {
        documents.tenant(context.tenant().tenantId(), false);
        var manifest = manifests.find(context.tenant().tenantId(), manifestId, false);
        require(
                manifest != null
                        && manifest.status().equals("ACTIVE")
                        && manifest.chunkCount() == manifest.importedChunkCount());
        var values = control.chunkIds(context.tenant().tenantId(), manifestId);
        require(values.size() == manifest.chunkCount());
        return values;
    }

    @Transactional(propagation = Propagation.NEVER)
    public void validateRebuildCompletion(
            ExecutionContext context,
            ResourceId jobId,
            int attempt,
            long fencingToken,
            String resultJson) {
        var result = object(resultJson);
        require(
                jobId != null
                        && attempt > 0
                        && fencingToken > 0
                        && List.of("REINDEX", "REEMBED").contains(result.path("jobType").asText()));
        var tenantId = context.tenant().tenantId();
        var documentId = new ResourceId(result.path("documentId").asText());
        var versionId = new ResourceId(result.path("versionId").asText());
        var manifestId = new ResourceId(result.path("manifestId").asText());
        var kbId = new ResourceId(result.path("kbId").asText());
        var state = documents.tenant(tenantId, false);
        require(!state.frozen());
        var document = documents.document(tenantId, documentId, false);
        require(
                document != null
                        && document.kbId().equals(kbId)
                        && !List.of("DELETING", "DELETED").contains(document.state()));
        var version = documents.version(tenantId, documentId, versionId, false);
        var manifest = manifests.find(tenantId, manifestId, false);
        require(
                version != null
                        && manifestId.equals(version.activeManifestId())
                        && jobId.equals(version.currentJobId())
                        && manifest != null
                        && manifest.versionId().equals(versionId)
                        && manifest.status().equals("ACTIVE")
                        && manifest.chunkCount() == manifest.importedChunkCount()
                        && manifest.objectKey()
                                .equals(result.path("manifestObject").path("objectKey").asText())
                        && manifest.sha256().equals(result.path("manifestSha256").asText())
                        && manifest.chunkCount() == result.path("chunkCount").asInt(-1));
        var command =
                new ManifestImport.Command(
                        tenantId,
                        kbId,
                        documentId,
                        versionId,
                        jobId,
                        manifestId,
                        attempt,
                        fencingToken,
                        manifest.objectKey(),
                        manifest.sha256());
        var allocation = jobs.requireValidating(command, false);
        var chunkIds = control.chunkIds(tenantId, manifestId);
        require(
                allocation.sourceSha256().equals(version.sourceSha256())
                        && allocation.parserSignature().equals(manifest.parserSignature())
                        && allocation.chunkSignature().equals(manifest.chunkSignature())
                        && allocation.chunkIds().equals(chunkIds)
                        && chunkIds.size() == manifest.chunkCount()
                        && !allocation.builds().isEmpty()
                        && allocation.builds().size() <= 2
                        && result.path("readyIndexBuilds").isArray()
                        && result.path("readyIndexBuilds").size() == allocation.builds().size());
        var seen = new HashSet<ResourceId>();
        for (var build : allocation.builds()) {
            require(
                    seen.add(build.indexBuildId())
                            && build.dimension() > 0
                            && build.indexedChunks() == manifest.chunkCount()
                            && build.checksum() != null
                            && build.checksum().matches("[a-f0-9]{64}")
                            && (build.generation().equals(state.generation())
                                    || build.generation().equals(state.targetGeneration())));
            var ready =
                    java.util.stream.StreamSupport.stream(
                                    result.path("readyIndexBuilds").spliterator(), false)
                            .filter(
                                    b ->
                                            b.path("indexBuildId")
                                                    .asText()
                                                    .equals(build.indexBuildId().value()))
                            .toList();
            require(ready.size() == 1);
            var declared = ready.getFirst();
            require(
                    declared.path("generation").asText().equals(build.generation())
                            && declared.path("embeddingSignature")
                                    .asText()
                                    .equals(build.embeddingSignature())
                            && declared.path("dimension").asInt(-1) == build.dimension()
                            && declared.path("expectedChunks").asInt(-1) == manifest.chunkCount()
                            && declared.path("indexedChunks").asInt(-1) == manifest.chunkCount()
                            && declared.path("checksum").asText().equals(build.checksum()));
        }
    }

    private ObjectNode object(String text) {
        try {
            var value = json.readTree(text);
            require(value != null && value.isObject());
            return (ObjectNode) value;
        } catch (IOException | IllegalArgumentException error) {
            throw new BusinessException(ErrorCode.EVIDENCE_INVALID);
        }
    }

    private static void require(boolean accepted) {
        if (!accepted) throw new BusinessException(ErrorCode.EVIDENCE_INVALID);
    }
}
