package com.zhuxing.cskb.governance.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhuxing.cskb.governance.infrastructure.persistence.entity.*;
import org.apache.ibatis.annotations.Param;

public interface GovernanceUsageMapper extends BaseMapper<ModelUsageEntity> {
    ModelUsageEntity find(@Param("callId") String callId);

    int insertUsage(@Param("e") ModelUsageEntity e);

    int updateUsage(@Param("e") ModelUsageEntity e);
}
