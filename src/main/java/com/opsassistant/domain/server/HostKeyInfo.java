package com.opsassistant.domain.server;

public record HostKeyInfo(
        String host,
        int port,
        String algorithm,
        String sha256Fingerprint,
        String expectedFingerprint
) {
    public boolean isMismatch() {
        return expectedFingerprint != null && !expectedFingerprint.isBlank()
                && !expectedFingerprint.equals(sha256Fingerprint);
    }
}
