package com.zhuxing.cskb.identity.application.gateway;

import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.identity.api.IdentityFacade;
import com.zhuxing.cskb.identity.api.TenantAdministration.*;
import java.util.List;

public interface TenantDirectoryGateway {
    List<IdentityFacade.Tenant> ownTenants(ResourceId user);

    Membership membership(ResourceId user, ResourceId tenant);

    ResourceId userForMember(ResourceId tenant, ResourceId member);

    CurrentTenant currentTenant(ResourceId tenant, ResourceId member);

    MemberPage members(
            ResourceId tenant,
            ResourceId actor,
            String status,
            String keyword,
            String cursor,
            int size);

    Member member(ResourceId tenant, ResourceId member);

    List<Role> roles(ResourceId tenant);
}
