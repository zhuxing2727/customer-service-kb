package com.zhuxing.cskb.conversation.infrastructure.persistence.repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.common.error.*;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.conversation.domain.model.TurnExecution;
import com.zhuxing.cskb.conversation.domain.repository.TurnExecutionRepository;
import com.zhuxing.cskb.conversation.infrastructure.persistence.mapper.ChatTurnMapper;

public final class MybatisTurnExecutionRepository implements TurnExecutionRepository {
    private final ChatTurnMapper mapper;
    private final ObjectMapper json;

    public MybatisTurnExecutionRepository(ChatTurnMapper mapper, ObjectMapper json) {
        this.mapper = mapper;
        this.json = json;
    }

    @Override
    public void save(ResourceId tenant, ResourceId turn, TurnExecution state) {
        try {
            if (mapper.execution(tenant.value(), turn.value(), json.writeValueAsString(state)) != 1)
                throw new BusinessException(ErrorCode.VERSION_CONFLICT);
        } catch (JsonProcessingException invalid) {
            throw new IllegalStateException("EXECUTION_STATE_INVALID", invalid);
        }
    }

    @Override
    public TurnExecution load(ResourceId tenant, ResourceId turn) {
        var row = mapper.find(tenant.value(), turn.value());
        if (row == null || row.evidenceSnapshotJson == null)
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        try {
            return json.treeToValue(
                    json.readTree(row.evidenceSnapshotJson).required("execution"),
                    TurnExecution.class);
        } catch (JsonProcessingException | IllegalArgumentException invalid) {
            throw new BusinessException(ErrorCode.DEPENDENCY_UNAVAILABLE);
        }
    }
}
