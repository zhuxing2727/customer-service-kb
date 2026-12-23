package com.zhuxing.cskb.governance.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhuxing.cskb.governance.infrastructure.persistence.entity.*;
import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Param;

public interface GovernanceConcurrencyMapper extends BaseMapper<ConcurrencyLeaseEntity> {
    List<Integer> lockEnvironment(
            @Param("tenantId") String tenantId, @Param("scopeKey") String scopeKey);

    int activeCount(
            @Param("tenantId") String tenantId,
            @Param("scopeKey") String scopeKey,
            @Param("now") Instant now);

    int activeScopedCount(@Param("scopeKey") String scopeKey, @Param("now") Instant now);

    int deleteScopedExpired(
            @Param("scopeKey") String scopeKey,
            @Param("slotNo") int slotNo,
            @Param("now") Instant now);

    int deleteExpired(
            @Param("tenantId") String tenantId,
            @Param("scopeKey") String scopeKey,
            @Param("slotNo") int slotNo,
            @Param("now") Instant now);

    int insertSlot(@Param("tenantId") String tenantId, @Param("e") ConcurrencyLeaseEntity e);

    List<ConcurrencyLeaseEntity> slots(@Param("token") String token, @Param("lock") boolean lock);

    int renew(
            @Param("token") String token,
            @Param("now") Instant now,
            @Param("expiry") Instant expiry);

    int release(@Param("token") String token);
}
