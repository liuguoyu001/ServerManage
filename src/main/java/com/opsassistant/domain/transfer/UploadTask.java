package com.opsassistant.domain.transfer;

import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

public class UploadTask {
    private final String id;
    private final Path localFile;
    private final String remoteDirectory;
    private volatile String targetFileName;
    private volatile long totalBytes;
    private volatile long transferredBytes;
    private volatile UploadStatus status;
    private volatile String errorSummary;
    private final AtomicBoolean cancelRequested = new AtomicBoolean(false);

    public UploadTask(Path localFile, String remoteDirectory, long totalBytes) {
        this.id = UUID.randomUUID().toString();
        this.localFile = localFile;
        this.remoteDirectory = remoteDirectory;
        this.targetFileName = localFile.getFileName().toString();
        this.totalBytes = totalBytes;
        this.transferredBytes = 0L;
        this.status = UploadStatus.PENDING;
        this.errorSummary = "";
    }

    public String getId() { return id; }
    public Path getLocalFile() { return localFile; }
    public String getRemoteDirectory() { return remoteDirectory; }

    public String getTargetFileName() { return targetFileName; }
    public void setTargetFileName(String targetFileName) { this.targetFileName = targetFileName; }

    public String getTargetFullPath() {
        if (remoteDirectory == null || remoteDirectory.isBlank() || "/".equals(remoteDirectory)) {
            return "/" + targetFileName;
        }
        return remoteDirectory.endsWith("/")
                ? remoteDirectory + targetFileName
                : remoteDirectory + "/" + targetFileName;
    }

    public long getTotalBytes() { return totalBytes; }
    public void setTotalBytes(long totalBytes) { this.totalBytes = totalBytes; }

    public long getTransferredBytes() { return transferredBytes; }
    public void setTransferredBytes(long transferredBytes) { this.transferredBytes = transferredBytes; }

    public double getProgress() {
        if (status == UploadStatus.COMPLETED) return 1.0;
        if (totalBytes <= 0) return 0.0;
        return Math.min(1.0, (double) transferredBytes / (double) totalBytes);
    }

    public UploadStatus getStatus() { return status; }
    public void setStatus(UploadStatus status) { this.status = status; }

    public String getErrorSummary() { return errorSummary; }
    public void setErrorSummary(String errorSummary) { this.errorSummary = errorSummary; }

    public void requestCancel() {
        this.cancelRequested.set(true);
    }

    public boolean isCancelRequested() {
        return this.cancelRequested.get();
    }

    public AtomicBoolean getCancelFlag() {
        return this.cancelRequested;
    }

    public void resetForRetry() {
        this.cancelRequested.set(false);
        this.transferredBytes = 0L;
        this.errorSummary = "";
        this.status = UploadStatus.PENDING;
    }
}
