package com.zhuxing.cskb.conversation.infrastructure.persistence.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.Instant;

@TableName("chat_messages")
public class ChatMessageEntity {
    @TableId(type = IdType.INPUT)
    public String id;

    public String tenantId;
    public String sessionId;
    public String turnId;
    public String role;
    public long sequenceNo;
    public String content;
    public String contentStatus;
    public String contentSha256;
    public Instant createdAt;
}
