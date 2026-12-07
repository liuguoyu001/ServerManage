package com.opsassistant.domain.transfer;

public record ConflictDecision(ConflictAction action, String newFileName) {
    public static ConflictDecision overwrite() {
        return new ConflictDecision(ConflictAction.OVERWRITE, null);
    }

    public static ConflictDecision skip() {
        return new ConflictDecision(ConflictAction.SKIP, null);
    }

    public static ConflictDecision rename(String newFileName) {
        return new ConflictDecision(ConflictAction.RENAME, newFileName);
    }

    public static ConflictDecision cancel() {
        return new ConflictDecision(ConflictAction.CANCEL, null);
    }
}
