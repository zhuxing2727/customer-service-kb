package com.zhuxing.cskb.knowledge.application.service;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.knowledge.api.ManifestImport;
import com.zhuxing.cskb.knowledge.application.gateway.ManifestJobGateway;
import com.zhuxing.cskb.knowledge.application.gateway.ManifestValidationGateway;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

public class ManifestImportApplicationService implements ManifestImport {
    private final ManifestJobGateway jobs;
    private final ManifestValidationGateway validator;
    private final ManifestImportTransactionService transactions;

    public ManifestImportApplicationService(
            ManifestJobGateway jobs,
            ManifestValidationGateway validator,
            ManifestImportTransactionService transactions) {
        this.jobs = jobs;
        this.validator = validator;
        this.transactions = transactions;
    }

    @Override
    @Transactional(propagation = Propagation.NEVER)
    public Imported importManifest(Command command) {
        if (command == null) throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        var allocation = jobs.requireValidating(command, false);
        var manifest = validator.validate(command, allocation);
        return transactions.store(command, allocation, manifest);
    }
}
