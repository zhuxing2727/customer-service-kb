package com.zhuxing.cskb.common.error;

public enum ErrorCode {
    VALIDATION_ERROR(400, "请求参数无效"),
    UNSUPPORTED_FILE(400, "文件格式不受支持"),
    AUTH_REQUIRED(401, "请先登录"),
    SESSION_EXPIRED(401, "登录已过期"),
    CSRF_INVALID(403, "请求验证失败"),
    TENANT_SUSPENDED(403, "企业已停用"),
    PASSWORD_CHANGE_REQUIRED(403, "请先修改临时密码"),
    RESOURCE_UNAVAILABLE(404, "资源不可用"),
    VERSION_CONFLICT(409, "资源已变更"),
    IDEMPOTENCY_CONFLICT(409, "幂等键与请求不一致"),
    TURN_IN_PROGRESS(409, "会话正在处理"),
    MIGRATION_FROZEN(409, "迁移期间请稍后重试"),
    FILE_TOO_LARGE(413, "文件过大"),
    REQUEST_TOO_LARGE(413, "请求过大"),
    DOCUMENT_UNPARSABLE(422, "文档解析失败"),
    EVIDENCE_INVALID(422, "证据无效"),
    QUOTA_EXCEEDED(429, "额度不足"),
    RATE_LIMITED(429, "请求过于频繁"),
    MODEL_UPSTREAM_ERROR(502, "模型服务异常"),
    SEARCH_UPSTREAM_ERROR(502, "检索服务异常"),
    DEPENDENCY_UNAVAILABLE(503, "依赖服务暂不可用"),
    SERVICE_BUSY(503, "服务繁忙"),
    FEATURE_DISABLED(503, "功能尚未启用"),
    MODEL_TIMEOUT(504, "模型处理超时"),
    RETRIEVAL_TIMEOUT(504, "检索超时"),
    INTERNAL_ERROR(500, "服务处理失败");

    private final int status;
    private final String safeMessage;

    ErrorCode(int status, String safeMessage) {
        this.status = status;
        this.safeMessage = safeMessage;
    }

    public int status() {
        return status;
    }

    public String safeMessage() {
        return safeMessage;
    }
}
