package com.zhuxing.cskb.governance.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhuxing.cskb.governance.infrastructure.persistence.entity.AuditEventEntity;
import org.apache.ibatis.annotations.Param;

public interface AuditEventMapper extends BaseMapper<AuditEventEntity> {
    int append(@Param("event") AuditEventEntity event);
}
