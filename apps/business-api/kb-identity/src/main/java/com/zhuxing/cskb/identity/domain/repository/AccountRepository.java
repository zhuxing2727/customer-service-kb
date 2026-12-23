package com.zhuxing.cskb.identity.domain.repository;

import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.identity.domain.model.Account;

/** A narrow global-account port; it exposes no KB/document reads. */
public interface AccountRepository {
    Account byLogin(String normalizedLogin);

    Account byId(ResourceId userId);

    void recordLogin(ResourceId userId);

    boolean updatePassword(ResourceId userId, long version, String hash);

    boolean incrementVersion(ResourceId userId, long version);
}
