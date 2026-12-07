package com.opsassistant.infrastructure.sftp;

import com.opsassistant.domain.server.HostKeyInfo;

public interface HostKeyPromptCallback {
    /**
     * Called when connecting to a host with no saved fingerprint.
     * Return true only if the user explicitly trusts the host key.
     */
    boolean confirmUnknownHostKey(HostKeyInfo info);

    /**
     * Called when the host key fingerprint differs from the saved fingerprint.
     * Connection is always blocked regardless of return.
     */
    void onHostKeyMismatch(HostKeyInfo info);

    /**
     * Called after an unknown host key is accepted so it can be persisted.
     */
    void onHostKeyAccepted(HostKeyInfo info);
}
