package com.zhuxing.cskb.ingestion.application.gateway;

import java.util.List;

public interface DeletionCopyStore {
    void deleteObjectPrefixes(String tenantId, List<String> prefixes);

    boolean objectPrefixesAbsent(String tenantId, List<String> prefixes);

    void deleteSearchScope(String tenantId, List<String> documentIds, List<String> kbIds);

    boolean searchScopeAbsent(String tenantId, List<String> documentIds, List<String> kbIds);
}
