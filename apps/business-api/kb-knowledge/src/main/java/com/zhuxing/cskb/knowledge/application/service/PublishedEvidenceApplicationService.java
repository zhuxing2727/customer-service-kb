package com.zhuxing.cskb.knowledge.application.service;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.knowledge.api.DocumentOperations;
import com.zhuxing.cskb.knowledge.api.KbCapability;
import com.zhuxing.cskb.knowledge.api.PublishedEvidence;
import com.zhuxing.cskb.knowledge.application.gateway.EvidenceAuthorization;
import com.zhuxing.cskb.knowledge.domain.model.DocumentData.*;
import com.zhuxing.cskb.knowledge.domain.repository.DocumentRepository;
import com.zhuxing.cskb.knowledge.domain.repository.IndexBuildRepository;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;

public final class PublishedEvidenceApplicationService implements PublishedEvidence {
    private final DocumentRepository documents;
    private final IndexBuildRepository builds;
    private final EvidenceAuthorization authorization;

    public PublishedEvidenceApplicationService(
            DocumentRepository documents, IndexBuildRepository builds) {
        this(documents, builds, null);
    }

    public PublishedEvidenceApplicationService(
            DocumentRepository documents,
            IndexBuildRepository builds,
            EvidenceAuthorization authorization) {
        this.documents = documents;
        this.builds = builds;
        this.authorization = authorization;
    }

    @Override
    public Snapshot snapshot(ResourceId tenantId, ResourceId memberId) {
        var tenant = documents.tenant(tenantId, false);
        if (!documents.activeMember(tenantId, memberId))
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        return new Snapshot(tenant.generation(), tenant.authzEpoch(), tenant.contentEpoch());
    }

    @Override
    public List<PublishedEvidence.Evidence> authorize(
            ResourceId tenantId,
            ResourceId memberId,
            String generation,
            List<Candidate> candidates) {
        return authorize(tenantId, memberId, generation, candidates, false);
    }

    @Override
    public List<PublishedEvidence.Evidence> authorizeHistorical(
            ResourceId tenantId, ResourceId memberId, List<Candidate> sources) {
        return authorize(
                tenantId, memberId, snapshot(tenantId, memberId).generation(), sources, true);
    }

    private List<PublishedEvidence.Evidence> authorize(
            ResourceId tenantId,
            ResourceId memberId,
            String generation,
            List<Candidate> candidates,
            boolean historical) {
        if (candidates == null
                || candidates.size() > 2000
                || generation == null
                || generation.isBlank()
                || generation.length() > 64)
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        var state = snapshot(tenantId, memberId);
        if (!state.generation().equals(generation) || candidates.isEmpty()) return List.of();
        var unique = candidates.stream().distinct().toList();
        for (var c : unique)
            if (c == null
                    || c.kbId() == null
                    || c.documentId() == null
                    || c.versionId() == null
                    || c.manifestId() == null
                    || c.indexBuildId() == null
                    || c.chunkId() == null) throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        if (historical) {
            if (authorization == null) throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
            for (var kb : unique.stream().map(Candidate::kbId).distinct().toList())
                authorization.requireKbRole(tenantId, memberId, kb, KbCapability.READ);
        }
        var approved = new LinkedHashMap<Candidate, PublishedEvidence.Evidence>();
        // Bound each SQL tuple batch without turning the full dependency check into an any-match
        // check.
        for (int offset = 0; offset < unique.size(); offset += 100) {
            var batch = unique.subList(offset, Math.min(unique.size(), offset + 100));
            var tuples =
                    batch.stream()
                            .map(
                                    c ->
                                            new EvidenceTuple(
                                                    c.kbId(),
                                                    c.documentId(),
                                                    c.versionId(),
                                                    c.manifestId(),
                                                    c.indexBuildId(),
                                                    c.chunkId()))
                            .toList();
            var rows =
                    historical
                            ? builds.historicalCandidates(tenantId, memberId, tuples)
                            : builds.authoritativeCandidates(
                                    tenantId, memberId, generation, tuples);
            for (var result : rows) {
                var s = result.source();
                var chunk = result.chunk();
                var candidate =
                        new Candidate(
                                s.kbId(),
                                s.documentId(),
                                s.versionId(),
                                s.manifestId(),
                                s.indexBuildId(),
                                s.chunkId());
                if (!batch.contains(candidate))
                    throw new BusinessException(ErrorCode.EVIDENCE_INVALID);
                approved.put(
                        candidate,
                        new PublishedEvidence.Evidence(
                                candidate,
                                result.title(),
                                chunk.content(),
                                chunk.contentSha256(),
                                chunk.tokenCount(),
                                chunk.chunkOrdinal(),
                                new DocumentOperations.Location(
                                        chunk.pageStart(),
                                        chunk.pageEnd(),
                                        chunk.headingPath(),
                                        chunk.charStart(),
                                        chunk.charEnd())));
            }
        }
        // A revocation or content change between SQL batches invalidates the entire approved set.
        if (!state.equals(snapshot(tenantId, memberId))) return List.of();
        return unique.stream().filter(approved::containsKey).map(approved::get).toList();
    }

    @Override
    public boolean revalidateAll(
            ResourceId tenantId,
            ResourceId memberId,
            String generation,
            List<Candidate> dependencies) {
        if (dependencies == null || dependencies.isEmpty()) return false;
        var expected = new HashSet<>(dependencies);
        var actual =
                authorize(tenantId, memberId, generation, dependencies).stream()
                        .map(PublishedEvidence.Evidence::source)
                        .collect(java.util.stream.Collectors.toSet());
        return expected.equals(actual);
    }
}
