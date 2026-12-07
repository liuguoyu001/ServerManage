package com.opsassistant.domain.server;

public enum ConnectionState {
    DISCONNECTED("未连接"),
    CONNECTING("连接中..."),
    CONNECTED("已连接"),
    ERROR("连接异常");

    private final String displayName;

    ConnectionState(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }
}
