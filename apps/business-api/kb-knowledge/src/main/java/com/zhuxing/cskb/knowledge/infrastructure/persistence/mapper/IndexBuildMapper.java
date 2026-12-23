package com.zhuxing.cskb.knowledge.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhuxing.cskb.knowledge.infrastructure.persistence.entity.*;
import java.util.List;
import org.apache.ibatis.annotations.Param;

public interface IndexBuildMapper extends BaseMapper<IndexBuildEntity> {
    List<DocumentChunkEntity> historicalCandidates(
            @Param("tenantId") String tenantId,
            @Param("memberId") String memberId,
            @Param("candidates") List<CandidateTuple> candidates);

    IndexBuildEntity find(@Param("tenantId") String tenantId, @Param("buildId") String buildId);

    IndexBuildEntity lock(@Param("tenantId") String tenantId, @Param("buildId") String buildId);

    int insertBuild(@Param("tenantId") String tenantId, @Param("entity") IndexBuildEntity entity);

    int retireActive(
            @Param("tenantId") String tenantId,
            @Param("manifestId") String manifestId,
            @Param("generation") String generation,
            @Param("exceptBuildId") String exceptBuildId);

    int retireManifestActive(
            @Param("tenantId") String tenantId, @Param("manifestId") String manifestId);

    int activate(@Param("tenantId") String tenantId, @Param("buildId") String buildId);

    int active(
            @Param("tenantId") String tenantId,
            @Param("manifestId") String manifestId,
            @Param("generation") String generation);

    int missingGeneration(
            @Param("tenantId") String tenantId, @Param("generation") String generation);

    List<DocumentChunkEntity> authoritativeCandidates(
            @Param("tenantId") String tenantId,
            @Param("memberId") String memberId,
            @Param("generation") String generation,
            @Param("candidates") List<CandidateTuple> candidates);

    record CandidateTuple(
            String kbId,
            String documentId,
            String versionId,
            String manifestId,
            String indexBuildId,
            String chunkId) {}
}
