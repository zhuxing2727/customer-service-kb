package com.zhuxing.cskb.knowledge.application.service;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.knowledge.api.ManifestImport;
import com.zhuxing.cskb.knowledge.application.gateway.ManifestJobGateway;
import com.zhuxing.cskb.knowledge.domain.model.DocumentData.*;
import com.zhuxing.cskb.knowledge.domain.repository.*;
import java.util.List;
import org.springframework.transaction.annotation.Transactional;

public class ManifestImportTransactionService {
    private final DocumentRepository documents;
    private final ManifestRepository manifests;
    private final IndexBuildRepository builds;
    private final ManifestJobGateway jobs;

    public ManifestImportTransactionService(
            DocumentRepository documents,
            ManifestRepository manifests,
            IndexBuildRepository builds,
            ManifestJobGateway jobs) {
        this.documents = documents;
        this.manifests = manifests;
        this.builds = builds;
        this.jobs = jobs;
    }

    @Transactional
    public ManifestImport.Imported store(
            ManifestImport.Command c,
            ManifestJobGateway.Allocation allocation,
            ValidatedManifest validated) {
        documents.tenant(c.tenantId(), true);
        documents.lockKnowledgeBase(c.tenantId(), c.kbId());
        var document = documents.document(c.tenantId(), c.documentId(), true);
        require(
                document != null
                        && document.kbId().equals(c.kbId())
                        && !List.of("DELETING", "DELETED").contains(document.state()));
        var version = documents.version(c.tenantId(), c.documentId(), c.versionId(), true);
        require(
                version != null
                        && c.jobId().equals(version.currentJobId())
                        && allocation.sourceSha256().equals(version.sourceSha256())
                        && allocation.parserSignature().equals(version.parserProfile())
                        && allocation.chunkSignature().equals(version.chunkProfile()));
        require(allocation.equals(jobs.requireValidating(c, true)));
        var previous = manifests.find(c.tenantId(), c.manifestId(), true);
        if (previous != null) {
            require(
                    previous.versionId().equals(c.versionId())
                            && previous.jobId().equals(c.jobId())
                            && previous.attempt() == c.attempt()
                            && previous.fencingToken() == c.fencingToken()
                            && previous.sha256().equals(c.manifestSha256())
                            && previous.objectKey().equals(c.manifestObjectKey())
                            && previous.contentSignature()
                                    .equals(validated.manifest().contentSignature())
                            && previous.chunkCount() == validated.chunks().size()
                            && previous.importedChunkCount() == previous.chunkCount()
                            && List.of("VALIDATED", "ACTIVE").contains(previous.status())
                            && manifests.countChunks(c.tenantId(), c.manifestId())
                                    == previous.chunkCount());
            for (var expected : validated.builds())
                require(sameBuild(builds.find(c.tenantId(), expected.id(), true), expected));
            return new ManifestImport.Imported(c.manifestId(), previous.chunkCount(), true);
        }
        manifests.insert(c.tenantId(), validated.manifest());
        manifests.insertChunks(c.tenantId(), validated.chunks());
        require(manifests.countChunks(c.tenantId(), c.manifestId()) == validated.chunks().size());
        for (var build : validated.builds()) {
            require(builds.find(c.tenantId(), build.id(), true) == null);
            builds.insert(c.tenantId(), build);
        }
        manifests.validated(c.tenantId(), c.manifestId(), validated.chunks().size());
        return new ManifestImport.Imported(c.manifestId(), validated.chunks().size(), false);
    }

    private boolean sameBuild(Build a, Build b) {
        return a != null
                && a.id().equals(b.id())
                && a.manifestId().equals(b.manifestId())
                && a.jobId().equals(b.jobId())
                && a.attempt() == b.attempt()
                && a.fencingToken() == b.fencingToken()
                && a.generation().equals(b.generation())
                && a.embeddingSignature().equals(b.embeddingSignature())
                && a.dimension() == b.dimension()
                && a.expectedChunks() == b.expectedChunks()
                && a.indexedChunks() == b.indexedChunks()
                && java.util.Objects.equals(a.checksum(), b.checksum())
                && a.physicalIndexRef().equals(b.physicalIndexRef())
                && List.of("READY", "ACTIVE").contains(a.status());
    }

    private static void require(boolean condition) {
        if (!condition) throw new BusinessException(ErrorCode.EVIDENCE_INVALID);
    }
}
