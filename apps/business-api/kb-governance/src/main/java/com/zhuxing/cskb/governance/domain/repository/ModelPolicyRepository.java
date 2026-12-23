package com.zhuxing.cskb.governance.domain.repository;

import com.zhuxing.cskb.governance.domain.model.*;
import java.util.List;

public interface ModelPolicyRepository {
    List<ControlledProfile> profiles();

    ControlledProfile profile(String id);

    TenantModelPolicy policy(String tenantId, boolean lock);

    boolean updatePolicy(String tenantId, long revision, String chatId, String rerankId);
}
