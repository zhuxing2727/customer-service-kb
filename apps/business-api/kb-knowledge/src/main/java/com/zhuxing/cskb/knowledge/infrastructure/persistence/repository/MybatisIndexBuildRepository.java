package com.zhuxing.cskb.knowledge.infrastructure.persistence.repository;

import static com.zhuxing.cskb.knowledge.infrastructure.persistence.repository.DocumentEntityConverter.*;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.knowledge.domain.model.DocumentData.*;
import com.zhuxing.cskb.knowledge.domain.repository.IndexBuildRepository;
import com.zhuxing.cskb.knowledge.infrastructure.persistence.mapper.IndexBuildMapper;
import java.util.List;

public final class MybatisIndexBuildRepository implements IndexBuildRepository {
    private final IndexBuildMapper mapper;

    public MybatisIndexBuildRepository(IndexBuildMapper mapper) {
        this.mapper = mapper;
    }

    private String scope(ResourceId tenantId) {
        return DocumentPersistenceScope.require(tenantId);
    }

    private void one(int changed) {
        if (changed != 1) throw new BusinessException(ErrorCode.VERSION_CONFLICT);
    }

    @Override
    public Build find(ResourceId tenantId, ResourceId buildId, boolean lock) {
        return build(
                lock
                        ? mapper.lock(scope(tenantId), buildId.value())
                        : mapper.find(scope(tenantId), buildId.value()));
    }

    @Override
    public void insert(ResourceId tenantId, Build build) {
        one(mapper.insertBuild(scope(tenantId), entity(build)));
    }

    @Override
    public void retireActive(
            ResourceId tenantId,
            ResourceId manifestId,
            String generation,
            ResourceId exceptBuildId) {
        mapper.retireActive(scope(tenantId), manifestId.value(), generation, exceptBuildId.value());
    }

    @Override
    public void retireManifestActive(ResourceId tenantId, ResourceId manifestId) {
        mapper.retireManifestActive(scope(tenantId), manifestId.value());
    }

    @Override
    public void activate(ResourceId tenantId, Build build) {
        one(mapper.activate(scope(tenantId), build.id().value()));
    }

    @Override
    public boolean active(ResourceId tenantId, ResourceId manifestId, String generation) {
        return mapper.active(scope(tenantId), manifestId.value(), generation) == 1;
    }

    @Override
    public boolean generationReady(ResourceId tenantId, String generation) {
        return mapper.missingGeneration(scope(tenantId), generation) == 0;
    }

    @Override
    public List<Evidence> historicalCandidates(
            ResourceId tenantId, ResourceId memberId, List<EvidenceTuple> sources) {
        if (sources.isEmpty()) return List.of();
        var tuples =
                sources.stream()
                        .map(
                                s ->
                                        new IndexBuildMapper.CandidateTuple(
                                                value(s.kbId()),
                                                value(s.documentId()),
                                                value(s.versionId()),
                                                value(s.manifestId()),
                                                value(s.indexBuildId()),
                                                value(s.chunkId())))
                        .toList();
        return mapper.historicalCandidates(scope(tenantId), memberId.value(), tuples).stream()
                .map(
                        e ->
                                new Evidence(
                                        new EvidenceTuple(
                                                id(e.getKbId()),
                                                id(e.getDocumentId()),
                                                id(e.getVersionId()),
                                                id(e.getManifestId()),
                                                id(e.getIndexBuildId()),
                                                id(e.getId())),
                                        e.getDocumentTitle(),
                                        chunk(e)))
                .toList();
    }

    @Override
    public List<Evidence> authoritativeCandidates(
            ResourceId tenantId,
            ResourceId memberId,
            String generation,
            List<EvidenceTuple> candidates) {
        if (candidates.isEmpty()) return List.of();
        var tuples =
                candidates.stream()
                        .map(
                                s ->
                                        new IndexBuildMapper.CandidateTuple(
                                                value(s.kbId()),
                                                value(s.documentId()),
                                                value(s.versionId()),
                                                value(s.manifestId()),
                                                value(s.indexBuildId()),
                                                value(s.chunkId())))
                        .toList();
        return mapper
                .authoritativeCandidates(scope(tenantId), memberId.value(), generation, tuples)
                .stream()
                .map(
                        e ->
                                new Evidence(
                                        new EvidenceTuple(
                                                id(e.getKbId()),
                                                id(e.getDocumentId()),
                                                id(e.getVersionId()),
                                                id(e.getManifestId()),
                                                id(e.getIndexBuildId()),
                                                id(e.getId())),
                                        e.getDocumentTitle(),
                                        chunk(e)))
                .toList();
    }
}
