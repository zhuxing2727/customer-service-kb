package com.zhuxing.cskb.platform.infrastructure.persistence.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

@TableName("inbox_events")
public record InboxEntity(@TableId String id, String payloadHash, String processingStatus) {}
