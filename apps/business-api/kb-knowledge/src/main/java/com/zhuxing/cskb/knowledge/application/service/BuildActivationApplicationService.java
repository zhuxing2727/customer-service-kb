package com.zhuxing.cskb.knowledge.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.knowledge.api.BuildActivation;
import com.zhuxing.cskb.knowledge.api.ManifestImport;
import com.zhuxing.cskb.knowledge.application.gateway.ManifestJobGateway;
import com.zhuxing.cskb.knowledge.domain.model.DocumentData.*;
import com.zhuxing.cskb.knowledge.domain.repository.*;
import java.util.HashSet;
import java.util.List;
import org.springframework.transaction.annotation.Transactional;

public class BuildActivationApplicationService implements BuildActivation {
    private final DocumentRepository documents;
    private final ManifestRepository manifests;
    private final IndexBuildRepository builds;
    private final ManifestJobGateway jobs;
    private final ObjectMapper json;

    public BuildActivationApplicationService(
            DocumentRepository documents,
            ManifestRepository manifests,
            IndexBuildRepository builds,
            ManifestJobGateway jobs,
            ObjectMapper json) {
        this.documents = documents;
        this.manifests = manifests;
        this.builds = builds;
        this.jobs = jobs;
        this.json = json;
    }

    @Override
    @Transactional
    public void activate(Command c) {
        require(
                c != null
                        && !c.indexBuildIds().isEmpty()
                        && c.indexBuildIds().size() <= 2
                        && new HashSet<>(c.indexBuildIds()).size() == c.indexBuildIds().size());
        var tenant = documents.tenant(c.tenantId(), true);
        require(!tenant.frozen());
        documents.lockKnowledgeBase(c.tenantId(), c.kbId());
        var document = documents.document(c.tenantId(), c.documentId(), true);
        require(
                document != null
                        && document.kbId().equals(c.kbId())
                        && !List.of("DELETING", "DELETED").contains(document.state()));
        var version = documents.version(c.tenantId(), c.documentId(), c.versionId(), true);
        require(version != null && c.jobId().equals(version.currentJobId()));
        var manifest = manifests.find(c.tenantId(), c.manifestId(), true);
        require(
                manifest != null
                        && manifest.versionId().equals(c.versionId())
                        && List.of("VALIDATED", "ACTIVE").contains(manifest.status())
                        && manifest.importedChunkCount() == manifest.chunkCount()
                        && manifests.countChunks(c.tenantId(), manifest.id())
                                == manifest.chunkCount());
        var check =
                new ManifestImport.Command(
                        c.tenantId(),
                        c.kbId(),
                        c.documentId(),
                        c.versionId(),
                        c.jobId(),
                        c.manifestId(),
                        c.attempt(),
                        c.fencingToken(),
                        manifest.objectKey(),
                        manifest.sha256());
        var allocation = jobs.requireValidating(check, true);
        require(
                allocation.sourceSha256().equals(version.sourceSha256())
                        && allocation.parserSignature().equals(manifest.parserSignature())
                        && allocation.chunkSignature().equals(manifest.chunkSignature()));
        require(
                new HashSet<>(c.indexBuildIds())
                        .equals(
                                new HashSet<>(
                                        allocation.builds().stream()
                                                .map(
                                                        ManifestJobGateway.BuildAllocation
                                                                ::indexBuildId)
                                                .toList())));
        if (c.reembed())
            require(
                    c.manifestId().equals(version.activeManifestId())
                            && manifest.status().equals("ACTIVE"));
        else
            require(
                    manifest.jobId().equals(c.jobId())
                            && manifest.attempt() == c.attempt()
                            && manifest.fencingToken() == c.fencingToken());
        var generations = new HashSet<String>();
        for (ResourceId id :
                c.indexBuildIds().stream()
                        .sorted(java.util.Comparator.comparing(ResourceId::value))
                        .toList()) {
            var assigned =
                    allocation.builds().stream()
                            .filter(a -> a.indexBuildId().equals(id))
                            .findFirst()
                            .orElseThrow();
            require(
                    generations.add(assigned.generation())
                            && (assigned.generation().equals(tenant.generation())
                                    || assigned.generation().equals(tenant.targetGeneration())));
            var build = builds.find(c.tenantId(), id, true);
            if (build == null && c.reembed()) {
                require(
                        assigned.indexedChunks() == manifest.chunkCount()
                                && assigned.checksum() != null
                                && assigned.checksum().matches("[a-f0-9]{64}")
                                && assigned.dimension() > 0
                                && assigned.embeddingSignature().matches("[a-f0-9]{64}")
                                && assigned.physicalIndexRef() != null
                                && assigned.physicalIndexRef()
                                        .matches("[a-z0-9][a-z0-9._-]{0,254}"));
                build =
                        new Build(
                                id,
                                c.manifestId(),
                                c.jobId(),
                                assigned.generation(),
                                c.attempt(),
                                c.fencingToken(),
                                assigned.embeddingSignature(),
                                assigned.dimension(),
                                assigned.physicalIndexRef(),
                                "READY",
                                manifest.chunkCount(),
                                assigned.indexedChunks(),
                                assigned.checksum());
                builds.insert(c.tenantId(), build);
            }
            require(
                    build != null
                            && build.manifestId().equals(c.manifestId())
                            && build.jobId().equals(c.jobId())
                            && build.attempt() == c.attempt()
                            && build.fencingToken() == c.fencingToken()
                            && build.generation().equals(assigned.generation())
                            && build.embeddingSignature().equals(assigned.embeddingSignature())
                            && build.dimension() == assigned.dimension()
                            && build.physicalIndexRef().equals(assigned.physicalIndexRef())
                            && java.util.Objects.equals(build.checksum(), assigned.checksum())
                            && build.expectedChunks() == manifest.chunkCount()
                            && build.indexedChunks() == manifest.chunkCount()
                            && List.of("READY", "ACTIVE").contains(build.status()));
            if (build.status().equals("READY")) {
                builds.retireActive(c.tenantId(), c.manifestId(), build.generation(), id);
                builds.activate(c.tenantId(), build);
            }
        }
        if (!c.reembed()) {
            require(
                    builds.active(c.tenantId(), c.manifestId(), tenant.generation())
                            && (tenant.targetGeneration() == null
                                    || builds.active(
                                            c.tenantId(),
                                            c.manifestId(),
                                            tenant.targetGeneration())));
            if (version.activeManifestId() != null
                    && !version.activeManifestId().equals(c.manifestId()))
                manifests.retire(c.tenantId(), version.activeManifestId());
            if (manifest.status().equals("VALIDATED"))
                manifests.activate(c.tenantId(), c.manifestId());
            try {
                var stats = json.readTree(manifest.indexTargetsJson());
                int pageCount = stats.path("pageCount").asInt(-1);
                manifests.activateVersion(
                        c.tenantId(),
                        c.documentId(),
                        c.versionId(),
                        c.manifestId(),
                        manifest.chunkCount(),
                        pageCount < 0 ? null : pageCount,
                        stats.path("normalizedCharacters").asLong(-1));
            } catch (java.io.IOException error) {
                throw new BusinessException(ErrorCode.EVIDENCE_INVALID);
            }
        }
        if (c.reembed()) {
            manifests.activateVersion(
                    c.tenantId(),
                    c.documentId(),
                    c.versionId(),
                    c.manifestId(),
                    manifest.chunkCount(),
                    version.pageCount(),
                    -1);
        }
        documents.bumpEpochs(c.tenantId());
    }

    @Override
    public boolean generationReady(ResourceId tenantId, String generation) {
        var tenant = documents.tenant(tenantId, false);
        require(
                generation != null
                        && !generation.isBlank()
                        && generation.length() <= 64
                        && (generation.equals(tenant.generation())
                                || generation.equals(tenant.targetGeneration())));
        return builds.generationReady(tenantId, generation);
    }

    private static void require(boolean condition) {
        if (!condition) throw new BusinessException(ErrorCode.EVIDENCE_INVALID);
    }
}
