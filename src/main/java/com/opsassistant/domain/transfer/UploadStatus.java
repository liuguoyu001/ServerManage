package com.opsassistant.domain.transfer;

public enum UploadStatus {
    PENDING("等待中"),
    CHECKING("检查中"),
    CONFLICT_WAIT("等待冲突确认"),
    UPLOADING("上传中"),
    COMPLETED("已完成"),
    SKIPPED("已跳过"),
    FAILED("失败"),
    CANCELLED("已取消");

    private final String displayName;

    UploadStatus(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }
}
