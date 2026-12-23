package com.zhuxing.cskb.governance.infrastructure.persistence.entity;

import com.baomidou.mybatisplus.annotation.*;

@TableName("tenants")
public class TenantModelPolicyEntity {
    @TableId(value = "id", type = IdType.INPUT)
    public String id;

    @TableField("default_chat_profile_id")
    public String defaultChatProfileId;

    @TableField("default_rerank_profile_id")
    public String defaultRerankProfileId;

    @TableField("active_embedding_profile_id")
    public String activeEmbeddingProfileId;

    @TableField("model_policy_revision")
    public long modelPolicyRevision;
}
