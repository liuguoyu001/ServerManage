package com.opsassistant.domain.server;

public enum AuthType {
    PASSWORD("密码认证"),
    PRIVATE_KEY("私钥认证");

    private final String displayName;

    AuthType(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }
}
