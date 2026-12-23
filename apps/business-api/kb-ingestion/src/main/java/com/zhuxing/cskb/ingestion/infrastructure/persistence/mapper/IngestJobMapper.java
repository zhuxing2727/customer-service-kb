package com.zhuxing.cskb.ingestion.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhuxing.cskb.ingestion.infrastructure.persistence.entity.IngestJobEntity;
import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Param;

public interface IngestJobMapper extends BaseMapper<IngestJobEntity> {
    IngestJobEntity succeededIngest(
            @Param("tenantId") String tenantId,
            @Param("versionId") String versionId,
            @Param("manifestId") String manifestId);

    int rebuildPending(
            @Param("tenantId") String tenantId,
            @Param("manifestId") String manifestId,
            @Param("generation") String generation);

    List<IngestJobEntity> validationDue(
            @Param("tenantId") String tenantId,
            @Param("now") Instant now,
            @Param("limit") int limit);

    IngestJobEntity find(@Param("tenantId") String tenantId, @Param("id") String id);

    IngestJobEntity lock(@Param("tenantId") String tenantId, @Param("id") String id);

    int insertRecord(@Param("row") IngestJobEntity row);

    int updateRecord(@Param("row") IngestJobEntity row);

    List<IngestJobEntity> recoverable(
            @Param("tenantId") String tenantId,
            @Param("now") Instant now,
            @Param("limit") int limit);

    int cancelDocumentJobs(
            @Param("tenantId") String tenantId, @Param("documentIds") List<String> documentIds);

    int acceptCompletionFence(
            @Param("tenantId") String tenantId,
            @Param("id") String id,
            @Param("attempt") int attempt,
            @Param("fence") long fence,
            @Param("worker") String worker,
            @Param("now") Instant now);
}
