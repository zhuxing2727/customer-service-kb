package com.zhuxing.cskb.knowledge.application.gateway;

import com.zhuxing.cskb.knowledge.api.ManifestImport;
import com.zhuxing.cskb.knowledge.domain.model.DocumentData.ValidatedManifest;

public interface ManifestValidationGateway {
    ValidatedManifest validate(
            ManifestImport.Command command, ManifestJobGateway.Allocation allocation);
}
