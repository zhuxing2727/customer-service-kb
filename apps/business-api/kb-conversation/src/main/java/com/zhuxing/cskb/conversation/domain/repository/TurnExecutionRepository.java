package com.zhuxing.cskb.conversation.domain.repository;

import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.conversation.domain.model.TurnExecution;

public interface TurnExecutionRepository {
    void save(ResourceId tenant, ResourceId turn, TurnExecution execution);

    TurnExecution load(ResourceId tenant, ResourceId turn);
}
