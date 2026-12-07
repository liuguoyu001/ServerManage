package com.opsassistant.domain.server;

import java.time.Instant;

public record RemoteFileEntry(
        String name,
        String fullPath,
        boolean directory,
        long size,
        Instant modifiedAt,
        String permissions
) {
    public boolean isHidden() {
        return name != null && name.startsWith(".");
    }
}
