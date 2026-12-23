package com.zhuxing.cskb.knowledge.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhuxing.cskb.knowledge.infrastructure.persistence.entity.DocumentEntity;
import java.util.List;
import org.apache.ibatis.annotations.Param;

public interface KnowledgeControlMapper extends BaseMapper<DocumentEntity> {
    record ControlRow(
            String generation,
            String targetGeneration,
            String profileId,
            long configRevision,
            long contentEpoch,
            String status) {}

    record ManifestRow(
            String documentId,
            String versionId,
            String manifestId,
            String fileObjectId,
            String parserSignature,
            String chunkSignature,
            String sourceSha256) {}

    record CoverageRow(long total, long ready) {}

    ControlRow control(@Param("tenantId") String tenantId, @Param("lock") boolean lock);

    int target(
            @Param("tenantId") String tenantId,
            @Param("generation") String generation,
            @Param("expectedRevision") long expectedRevision);

    int switchActive(
            @Param("tenantId") String tenantId,
            @Param("expected") ControlRow expected,
            @Param("generation") String generation,
            @Param("profileId") String profileId,
            @Param("retainedGeneration") String retainedGeneration);

    List<ManifestRow> published(
            @Param("tenantId") String tenantId,
            @Param("generation") String generation,
            @Param("afterManifestId") String afterManifestId,
            @Param("limit") int limit);

    CoverageRow coverage(
            @Param("tenantId") String tenantId,
            @Param("generation") String generation,
            @Param("signature") String signature,
            @Param("dimension") int dimension);

    List<String> chunkIds(
            @Param("tenantId") String tenantId, @Param("manifestId") String manifestId);

    ManifestRow version(@Param("tenantId") String tenantId, @Param("versionId") String versionId);
}
