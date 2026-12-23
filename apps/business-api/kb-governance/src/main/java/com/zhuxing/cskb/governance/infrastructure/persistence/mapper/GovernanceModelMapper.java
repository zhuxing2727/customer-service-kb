package com.zhuxing.cskb.governance.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhuxing.cskb.governance.infrastructure.persistence.entity.*;
import java.util.List;
import org.apache.ibatis.annotations.Param;

public interface GovernanceModelMapper extends BaseMapper<ModelProfileEntity> {
    List<ModelProfileEntity> profiles();

    ModelProfileEntity profile(@Param("id") String id);

    TenantModelPolicyEntity readPolicy(@Param("tenantId") String tenantId);

    TenantModelPolicyEntity lockPolicy(@Param("tenantId") String tenantId);

    int updatePolicy(
            @Param("tenantId") String tenantId,
            @Param("revision") long revision,
            @Param("chatId") String chatId,
            @Param("rerankId") String rerankId);
}
