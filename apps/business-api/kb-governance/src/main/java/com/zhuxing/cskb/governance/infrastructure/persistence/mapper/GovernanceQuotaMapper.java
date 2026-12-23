package com.zhuxing.cskb.governance.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhuxing.cskb.governance.infrastructure.persistence.entity.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Param;

public interface GovernanceQuotaMapper extends BaseMapper<QuotaPolicyEntity> {
    List<QuotaPolicyEntity> lockCurrent(
            @Param("scopeType") String scopeType,
            @Param("scopeId") String scopeId,
            @Param("now") Instant now);

    QuotaPolicyEntity find(@Param("id") String id, @Param("lock") boolean lock);

    List<QuotaPolicyEntity> list(@Param("from") Instant from, @Param("to") Instant to);

    int reserve(
            @Param("id") String id, @Param("tokens") long tokens, @Param("cost") BigDecimal cost);

    int release(
            @Param("id") String id, @Param("tokens") long tokens, @Param("cost") BigDecimal cost);

    int settle(
            @Param("id") String id,
            @Param("reservedTokens") long reservedTokens,
            @Param("reservedCost") BigDecimal reservedCost,
            @Param("tokens") long tokens,
            @Param("cost") BigDecimal cost);

    int updateLimits(
            @Param("id") String id,
            @Param("version") long version,
            @Param("requests") long requests,
            @Param("tokens") long tokens,
            @Param("cost") BigDecimal cost,
            @Param("concurrency") int concurrency);
}
