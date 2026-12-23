package com.zhuxing.cskb.governance.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhuxing.cskb.governance.infrastructure.persistence.entity.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Param;

public interface GovernanceCallMapper extends BaseMapper<ModelCallReservationEntity> {
    ModelCallReservationEntity find(@Param("callId") String callId, @Param("lock") boolean lock);

    int insertCall(@Param("e") ModelCallReservationEntity e);

    int dispatch(@Param("id") String id, @Param("version") long version, @Param("now") Instant now);

    int unknown(
            @Param("id") String id,
            @Param("version") long version,
            @Param("providerId") String providerId,
            @Param("next") Instant next);

    int complete(
            @Param("id") String id,
            @Param("version") long version,
            @Param("state") String state,
            @Param("hash") String hash,
            @Param("cost") BigDecimal cost,
            @Param("providerId") String providerId,
            @Param("now") Instant now);

    int release(@Param("id") String id, @Param("version") long version, @Param("now") Instant now);

    int flagConflict(
            @Param("id") String id,
            @Param("allocations") String allocations,
            @Param("next") Instant next);

    List<String> recovery(@Param("now") Instant now, @Param("limit") int limit);
}
