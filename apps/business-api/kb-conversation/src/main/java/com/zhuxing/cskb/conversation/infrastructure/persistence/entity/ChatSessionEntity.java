package com.zhuxing.cskb.conversation.infrastructure.persistence.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.Instant;

@TableName("chat_sessions")
public class ChatSessionEntity {
    @TableId(type = IdType.INPUT)
    public String id;

    public String tenantId;
    public String ownerMemberId;
    public String title;
    public String kbScopeJson;
    public String status;
    public String activeTurnId;
    public long lastSequenceNo;
    public long rowVersion;
    public Instant createdAt;
}
