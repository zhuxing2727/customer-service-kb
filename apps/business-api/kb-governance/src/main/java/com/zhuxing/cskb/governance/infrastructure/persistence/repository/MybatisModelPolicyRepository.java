package com.zhuxing.cskb.governance.infrastructure.persistence.repository;

import com.zhuxing.cskb.governance.domain.model.*;
import com.zhuxing.cskb.governance.domain.repository.ModelPolicyRepository;
import com.zhuxing.cskb.governance.infrastructure.persistence.converter.GovernanceEntityConverter;
import com.zhuxing.cskb.governance.infrastructure.persistence.mapper.GovernanceModelMapper;
import java.util.List;

public final class MybatisModelPolicyRepository implements ModelPolicyRepository {
    private final GovernanceModelMapper mapper;
    private final GovernanceEntityConverter converter = new GovernanceEntityConverter();

    public MybatisModelPolicyRepository(GovernanceModelMapper mapper) {
        this.mapper = mapper;
    }

    public List<ControlledProfile> profiles() {
        return mapper.profiles().stream().map(converter::domain).toList();
    }

    public ControlledProfile profile(String id) {
        return converter.domain(mapper.profile(id));
    }

    public TenantModelPolicy policy(String tenantId, boolean lock) {
        return converter.domain(lock ? mapper.lockPolicy(tenantId) : mapper.readPolicy(tenantId));
    }

    public boolean updatePolicy(String tenantId, long revision, String chatId, String rerankId) {
        return mapper.updatePolicy(tenantId, revision, chatId, rerankId) == 1;
    }
}
