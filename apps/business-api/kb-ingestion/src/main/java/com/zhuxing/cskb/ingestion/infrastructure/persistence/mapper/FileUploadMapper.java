package com.zhuxing.cskb.ingestion.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhuxing.cskb.ingestion.infrastructure.persistence.entity.FileUploadEntity;
import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Param;

public interface FileUploadMapper extends BaseMapper<FileUploadEntity> {
    List<FileUploadEntity> forScope(
            @Param("tenantId") String tenantId,
            @Param("kbId") String kbId,
            @Param("fileIds") List<String> fileIds);

    FileUploadEntity find(@Param("tenantId") String tenantId, @Param("id") String id);

    FileUploadEntity lock(@Param("tenantId") String tenantId, @Param("id") String id);

    int insertRecord(@Param("row") FileUploadEntity row);

    int updateRecord(@Param("row") FileUploadEntity row);

    List<FileUploadEntity> expired(
            @Param("tenantId") String tenantId,
            @Param("before") Instant before,
            @Param("limit") int limit);
}
