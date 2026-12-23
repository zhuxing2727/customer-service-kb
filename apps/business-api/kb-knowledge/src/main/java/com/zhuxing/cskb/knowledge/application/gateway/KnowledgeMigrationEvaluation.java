package com.zhuxing.cskb.knowledge.application.gateway;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.id.ResourceId;

/** Real fixed-set evaluation evidence; invocation runs outside the control-row transaction. */
public interface KnowledgeMigrationEvaluation {
    record Result(String reportRef, boolean passed) {}

    Result evaluate(
            ExecutionContext context,
            String generation,
            ResourceId profileId,
            long configRevision,
            long contentEpoch,
            long total,
            long ready);
}
