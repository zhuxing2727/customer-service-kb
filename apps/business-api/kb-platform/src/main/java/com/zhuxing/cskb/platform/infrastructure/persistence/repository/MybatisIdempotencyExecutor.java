package com.zhuxing.cskb.platform.infrastructure.persistence.repository;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.IdGenerator;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.platform.api.IdempotencyExecutor;
import com.zhuxing.cskb.platform.infrastructure.context.ExecutionContexts;
import com.zhuxing.cskb.platform.infrastructure.idempotency.CanonicalRequest;
import com.zhuxing.cskb.platform.infrastructure.idempotency.ReplayPolicy;
import com.zhuxing.cskb.platform.infrastructure.persistence.entity.IdempotencyEntity;
import com.zhuxing.cskb.platform.infrastructure.persistence.mapper.IdempotencyMapper;
import java.nio.charset.StandardCharsets;
import java.util.function.Supplier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

public final class MybatisIdempotencyExecutor implements IdempotencyExecutor {
    private final IdempotencyMapper mapper;
    private final IdGenerator ids;
    private final TransactionTemplate tx;
    private final CanonicalRequest canonical;
    private final ReplayPolicy replay;
    private final ObjectMapper json;

    public MybatisIdempotencyExecutor(
            IdempotencyMapper mapper,
            IdGenerator ids,
            PlatformTransactionManager manager,
            ObjectMapper json,
            ReplayPolicy replay) {
        this.mapper = mapper;
        this.ids = ids;
        this.tx = new TransactionTemplate(manager);
        this.canonical = new CanonicalRequest(json);
        this.json = json;
        this.replay = replay;
    }

    @Override
    public Result execute(
            ExecutionContext context,
            String operation,
            String key,
            Object request,
            Supplier<Result> work) {
        if (context.tenant() == null
                || context.tenant().memberId() == null
                || operation == null
                || !operation.matches("[A-Za-z][A-Za-z0-9._:-]{0,95}")
                || key == null
                || !key.matches("[!-~]{1,128}"))
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("IDEMPOTENCY_MUST_OWN_TRANSACTION");
        String hash = canonical.hash(request);
        try (var ignored = ExecutionContexts.open(context)) {
            try {
                return tx.execute(
                        status -> {
                            var previous = find(context, operation, key);
                            if (previous != null) return replay(previous, hash);
                            String id = ids.next().value();
                            mapper.begin(
                                    id,
                                    context.tenant().tenantId().value(),
                                    context.tenant().memberId().value(),
                                    operation,
                                    key,
                                    hash);
                            Result result = work.get();
                            validateSummary(result);
                            if (mapper.complete(
                                            id,
                                            context.tenant().tenantId().value(),
                                            result.resourceType(),
                                            result.resourceId().value(),
                                            result.httpStatus(),
                                            result.summaryJson())
                                    != 1)
                                throw new IllegalStateException("IDEMPOTENCY_COMPLETION_LOST");
                            return result;
                        });
            } catch (DuplicateKeyException race) {
                // The failed transaction has ended before the authoritative winner is read.
                return tx.execute(
                        status -> {
                            var previous = find(context, operation, key);
                            if (previous == null) throw race;
                            return replay(previous, hash);
                        });
            }
        }
    }

    private IdempotencyEntity find(ExecutionContext context, String operation, String key) {
        return mapper.find(
                context.tenant().tenantId().value(),
                context.tenant().memberId().value(),
                operation,
                key);
    }

    private Result replay(IdempotencyEntity row, String hash) {
        replay.requireMatchingRequest(row.requestHash(), hash);
        if (!row.status().equals("SUCCEEDED")) throw new BusinessException(ErrorCode.SERVICE_BUSY);
        return new Result(
                row.resourceType(),
                new ResourceId(row.resourceId()),
                row.httpStatus(),
                row.responseSummaryJson());
    }

    private void validateSummary(Result result) {
        try {
            if (result == null
                    || result.resourceId() == null
                    || result.httpStatus() < 200
                    || result.httpStatus() > 299
                    || result.resourceType() == null
                    || !result.resourceType().matches("[A-Z_]{1,32}")
                    || result.summaryJson() == null
                    || result.summaryJson().getBytes(StandardCharsets.UTF_8).length > 16384)
                throw new IllegalArgumentException("INVALID_IDEMPOTENCY_RESULT");
            var summary = json.readTree(result.summaryJson());
            if (!summary.isObject() || summary.path("schemaVersion").asInt() != 1)
                throw new IllegalArgumentException("INVALID_IDEMPOTENCY_SUMMARY");
            var names = summary.fieldNames();
            while (names.hasNext()) {
                String name = names.next();
                if (!name.equals("schemaVersion")
                        && !name.equals("status")
                        && !name.equals("resourceType")
                        && !name.matches("[a-zA-Z]+Id"))
                    throw new IllegalArgumentException(
                            "IDEMPOTENCY_SUMMARY_MUST_CONTAIN_ONLY_RESOURCE_MAPPING");
            }
        } catch (java.io.IOException ex) {
            throw new IllegalArgumentException("INVALID_IDEMPOTENCY_SUMMARY", ex);
        }
    }
}
