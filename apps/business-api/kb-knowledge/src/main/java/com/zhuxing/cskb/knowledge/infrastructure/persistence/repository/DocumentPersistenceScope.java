package com.zhuxing.cskb.knowledge.infrastructure.persistence.repository;

import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.platform.infrastructure.context.ExecutionContexts;

final class DocumentPersistenceScope {
    private DocumentPersistenceScope() {}

    static String require(ResourceId tenantId) {
        if (!ExecutionContexts.requireTenant().tenantId().equals(tenantId)) {
            throw new IllegalStateException("KNOWLEDGE_TENANT_SCOPE_MISMATCH");
        }
        return tenantId.value();
    }
}
