package com.zhuxing.cskb.ingestion.application.gateway;

import java.net.URI;
import java.util.Map;

public interface DeletionStorageSigning {
    record Request(URI uri, Map<String, String> headers) {}

    Request sign(String method, String key, Map<String, String> query);
}
