package com.opsassistant.domain.ai;

public enum AiTestErrorType {
    NONE("正常"),
    INVALID_URL("地址格式错误"),
    AUTH_FAILED("认证失败"),
    MODEL_NOT_FOUND("模型不存在"),
    RATE_LIMITED("请求限流"),
    TIMEOUT("请求超时"),
    INCOMPATIBLE_RESPONSE("响应格式不兼容"),
    CAPABILITY_NOT_SUPPORTED("服务商不支持该能力"),
    NETWORK_ERROR("网络连接失败"),
    UNKNOWN("未知错误");

    private final String displayName;

    AiTestErrorType(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }
}
