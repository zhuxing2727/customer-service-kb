package com.zhuxing.cskb.governance.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhuxing.cskb.governance.infrastructure.persistence.entity.*;
import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Param;

public interface GovernanceQueryMapper extends BaseMapper<GovernanceAuditReadEntity> {
    List<UsageSummaryEntity> usage(
            @Param("from") Instant from,
            @Param("to") Instant to,
            @Param("profileId") String profileId,
            @Param("purpose") String purpose);

    List<GovernanceAuditReadEntity> audits(
            @Param("from") Instant from,
            @Param("to") Instant to,
            @Param("action") String action,
            @Param("actorId") String actorId,
            @Param("resourceType") String resourceType,
            @Param("outcome") String outcome,
            @Param("afterTime") Instant afterTime,
            @Param("afterId") String afterId,
            @Param("upperTime") Instant upperTime,
            @Param("upperId") String upperId);
}
