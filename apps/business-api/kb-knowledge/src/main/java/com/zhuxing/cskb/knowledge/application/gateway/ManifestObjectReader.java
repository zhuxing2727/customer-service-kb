package com.zhuxing.cskb.knowledge.application.gateway;

import com.zhuxing.cskb.common.id.ResourceId;
import java.io.InputStream;

/**
 * Returns an immutable, tenant-scoped object stream. The caller enforces its own byte bounds and
 * SHA.
 */
public interface ManifestObjectReader {
    InputStream open(ResourceId tenantId, String objectKey);
}
