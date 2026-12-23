package com.zhuxing.cskb.governance.infrastructure.persistence.entity;

import com.baomidou.mybatisplus.annotation.*;

@TableName("model_profiles")
public class ModelProfileEntity {
    @TableId(value = "id", type = IdType.INPUT)
    public String id;

    @TableField("name")
    public String name;

    @TableField("model_type")
    public String modelType;

    @TableField("provider_code")
    public String providerCode;

    @TableField("model_name")
    public String modelName;

    @TableField("profile_revision")
    public int profileRevision;

    @TableField("max_input_tokens")
    public int maxInputTokens;

    @TableField("max_output_tokens")
    public Integer maxOutputTokens;

    @TableField("embedding_dimension")
    public Integer embeddingDimension;

    @TableField("config_signature")
    public String configSignature;

    @TableField("status")
    public String status;
}
