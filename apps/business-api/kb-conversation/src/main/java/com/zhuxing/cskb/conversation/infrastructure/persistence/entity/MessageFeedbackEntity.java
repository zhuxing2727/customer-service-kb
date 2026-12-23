package com.zhuxing.cskb.conversation.infrastructure.persistence.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

@TableName("message_feedback")
public class MessageFeedbackEntity {
    @TableId(type = IdType.INPUT)
    public String id;

    public String tenantId;
    public String messageId;
    public String memberId;
    public String rating;
    public String reasonCode;
    public String comment;
}
