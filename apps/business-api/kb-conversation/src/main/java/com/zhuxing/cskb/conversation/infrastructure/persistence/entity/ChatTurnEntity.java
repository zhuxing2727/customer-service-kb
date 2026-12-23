package com.zhuxing.cskb.conversation.infrastructure.persistence.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import java.time.Instant;

@TableName("chat_turns")
public class ChatTurnEntity {
    @TableId(type = IdType.INPUT)
    public String id;

    public String tenantId;
    public String sessionId;
    public String requestedBy;
    public int turnNo;
    public String idempotencyKey;
    public String requestHash;
    public String status;
    public String failureCode;
    public String retrievalGeneration;
    public long authzEpochSnapshot;
    public Instant startedAt;
    public Instant updatedAt;
    public String evidenceSnapshotJson;
    public String modelProfileId;
    public String promptVersion;
    public String currency;
    public BigDecimal reservedCost;
    public String traceId;
    public String retryOfTurnId;
}
