package com.zhuxing.cskb.identity.application.gateway;

import com.zhuxing.cskb.common.id.ResourceId;
import java.util.function.Supplier;

/** Establishes a technical SQL scope; membership authorization remains explicit. */
public interface TenantExecution {
    <T> T within(ResourceId tenantId, ResourceId memberId, Supplier<T> work);
}
