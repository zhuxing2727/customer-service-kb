package com.zhuxing.cskb.conversation.infrastructure.persistence.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.Instant;

@TableName("turn_sources")
public class TurnSourceEntity {
    @TableId(type = IdType.INPUT)
    public String id;

    public String tenantId;
    public String turnId;
    public String kbId;
    public String documentId;
    public String versionId;
    public String manifestId;
    public String chunkId;
    public String indexBuildId;
    public String generation;
    public String contentSha256;
    public long authzEpoch;
    public String sourceState;
    public Instant checkedAt;
}
