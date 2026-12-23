package com.zhuxing.cskb.conversation.infrastructure.persistence.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

@TableName("message_citations")
public class MessageCitationEntity {
    @TableId(type = IdType.INPUT)
    public String id;

    public String tenantId;
    public String messageId;
    public int citationNo;
    public String documentId;
    public String versionId;
    public String manifestId;
    public String chunkId;
    public String documentTitleSnapshot;
    public String locationSnapshotJson;
    public String excerptSnapshot;
    public String sourceContentSha256;
    public String status;
}
