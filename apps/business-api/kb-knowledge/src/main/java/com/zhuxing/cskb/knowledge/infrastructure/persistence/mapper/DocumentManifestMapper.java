package com.zhuxing.cskb.knowledge.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhuxing.cskb.knowledge.infrastructure.persistence.entity.*;
import org.apache.ibatis.annotations.Param;

public interface DocumentManifestMapper extends BaseMapper<DocumentManifestEntity> {
    DocumentManifestEntity find(
            @Param("tenantId") String tenantId, @Param("manifestId") String manifestId);

    DocumentManifestEntity lock(
            @Param("tenantId") String tenantId, @Param("manifestId") String manifestId);

    int insertManifest(
            @Param("tenantId") String tenantId, @Param("entity") DocumentManifestEntity entity);

    int validated(
            @Param("tenantId") String tenantId,
            @Param("manifestId") String manifestId,
            @Param("count") int count);

    int retire(@Param("tenantId") String tenantId, @Param("manifestId") String manifestId);

    int activate(@Param("tenantId") String tenantId, @Param("manifestId") String manifestId);
}
