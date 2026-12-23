package com.zhuxing.cskb.boot.bootstrap;

import com.zhuxing.cskb.common.context.*;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.identity.application.gateway.TenantExecution;
import com.zhuxing.cskb.platform.infrastructure.context.ExecutionContexts;
import java.util.function.Supplier;

public final class IdentityTenantExecution implements TenantExecution {
    public <T> T within(ResourceId tenant, ResourceId member, Supplier<T> work) {
        var parent = ExecutionContexts.current();
        if (parent == null) throw new IllegalStateException("REQUEST_CONTEXT_REQUIRED");
        try (var scope =
                ExecutionContexts.open(
                        new ExecutionContext(
                                parent.request(), new TenantContext(tenant, member)))) {
            return work.get();
        }
    }
}
