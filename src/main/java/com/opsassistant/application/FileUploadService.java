package com.opsassistant.application;

import com.opsassistant.domain.transfer.ConflictAction;
import com.opsassistant.domain.transfer.ConflictDecision;
import com.opsassistant.domain.transfer.UploadStatus;
import com.opsassistant.domain.transfer.UploadTask;
import com.opsassistant.infrastructure.sftp.SftpException;
import com.opsassistant.infrastructure.sftp.SftpGateway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.BiFunction;
import java.util.function.Consumer;

public class FileUploadService {
    private static final Logger log = LoggerFactory.getLogger(FileUploadService.class);

    private final ServerConnectionService connectionService;
    private final List<UploadTask> tasks = new CopyOnWriteArrayList<>();
    private final List<Consumer<UploadTask>> taskListeners = new CopyOnWriteArrayList<>();
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "sftp-upload-worker");
        t.setDaemon(true);
        return t;
    });

    private volatile UploadTask currentRunningTask;
    private volatile Future<?> currentFuture;
    private volatile BiFunction<UploadTask, String, ConflictDecision> conflictResolver;

    public FileUploadService(ServerConnectionService connectionService) {
        this.connectionService = connectionService;
    }

    public void setConflictResolver(BiFunction<UploadTask, String, ConflictDecision> conflictResolver) {
        this.conflictResolver = conflictResolver;
    }

    public void addTaskListener(Consumer<UploadTask> listener) {
        taskListeners.add(listener);
    }

    public List<UploadTask> getTasks() {
        return Collections.unmodifiableList(tasks);
    }

    public List<UploadTask> enqueueFiles(List<Path> localFiles, String remoteDirectory) {
        List<UploadTask> created = new ArrayList<>();
        for (Path file : localFiles) {
            if (file == null || Files.isDirectory(file)) {
                continue;
            }
            long size = 0L;
            try {
                if (Files.exists(file)) {
                    size = Files.size(file);
                }
            } catch (IOException ignored) {}

            UploadTask task = new UploadTask(file, remoteDirectory, size);
            tasks.add(task);
            created.add(task);
            notifyListeners(task);
            submitTask(task);
        }
        return created;
    }

    public void cancelCurrent() {
        UploadTask current = currentRunningTask;
        if (current != null) {
            current.requestCancel();
        }
        Future<?> future = currentFuture;
        if (future != null) {
            future.cancel(true);
        }
    }

    public void cancelAll() {
        for (UploadTask task : tasks) {
            if (task.getStatus() == UploadStatus.PENDING
                    || task.getStatus() == UploadStatus.CHECKING
                    || task.getStatus() == UploadStatus.CONFLICT_WAIT
                    || task.getStatus() == UploadStatus.UPLOADING) {
                task.requestCancel();
                if (task.getStatus() == UploadStatus.PENDING) {
                    task.setStatus(UploadStatus.CANCELLED);
                    task.setErrorSummary("用户取消");
                    notifyListeners(task);
                }
            }
        }
        cancelCurrent();
    }

    public int retryFailed() {
        int count = 0;
        for (UploadTask task : tasks) {
            if (task.getStatus() == UploadStatus.FAILED) {
                task.resetForRetry();
                notifyListeners(task);
                submitTask(task);
                count++;
            }
        }
        return count;
    }

    public void clearFinished() {
        tasks.removeIf(t -> t.getStatus() == UploadStatus.COMPLETED
                || t.getStatus() == UploadStatus.SKIPPED
                || t.getStatus() == UploadStatus.CANCELLED);
    }

    public boolean hasActiveTasks() {
        return tasks.stream().anyMatch(t ->
                t.getStatus() == UploadStatus.PENDING
                        || t.getStatus() == UploadStatus.CHECKING
                        || t.getStatus() == UploadStatus.CONFLICT_WAIT
                        || t.getStatus() == UploadStatus.UPLOADING);
    }

    public void shutdown() {
        cancelAll();
        executor.shutdownNow();
    }

    private void submitTask(UploadTask task) {
        currentFuture = executor.submit(() -> executeTask(task));
    }

    void executeTask(UploadTask task) {
        if (task.isCancelRequested()) {
            task.setStatus(UploadStatus.CANCELLED);
            task.setErrorSummary("用户取消");
            notifyListeners(task);
            return;
        }

        currentRunningTask = task;
        try {
            task.setStatus(UploadStatus.CHECKING);
            task.setErrorSummary("");
            notifyListeners(task);

            Path localFile = task.getLocalFile();
            if (!Files.exists(localFile) || !Files.isReadable(localFile)) {
                failTask(task, "本地文件不存在或不可读：" + localFile.getFileName());
                return;
            }
            try {
                task.setTotalBytes(Files.size(localFile));
            } catch (IOException e) {
                failTask(task, "无法读取本地文件大小：" + localFile.getFileName());
                return;
            }

            if (!connectionService.isConnected()) {
                failTask(task, "未连接到 SFTP 服务器，无法上传至 " + task.getTargetFullPath());
                return;
            }

            SftpGateway gateway = connectionService.getActiveGateway();
            if (!gateway.isDirectoryWritable(task.getRemoteDirectory())) {
                failTask(task, "远程目录不存在或无写权限：" + task.getRemoteDirectory());
                return;
            }

            // Conflict check loop (in case renamed file also exists)
            while (gateway.exists(task.getTargetFullPath())) {
                task.setStatus(UploadStatus.CONFLICT_WAIT);
                notifyListeners(task);

                ConflictDecision decision = resolveConflict(task);
                if (decision == null || decision.action() == ConflictAction.CANCEL) {
                    task.requestCancel();
                    task.setStatus(UploadStatus.CANCELLED);
                    task.setErrorSummary("同名冲突已取消");
                    notifyListeners(task);
                    return;
                }
                if (decision.action() == ConflictAction.SKIP) {
                    task.setStatus(UploadStatus.SKIPPED);
                    task.setErrorSummary("远程同名文件，已跳过");
                    notifyListeners(task);
                    return;
                }
                if (decision.action() == ConflictAction.OVERWRITE) {
                    break;
                }
                if (decision.action() == ConflictAction.RENAME) {
                    String newName = decision.newFileName();
                    if (newName == null || newName.isBlank() || newName.contains("/") || newName.contains("\\")) {
                        failTask(task, "无效的重命名文件名");
                        return;
                    }
                    task.setTargetFileName(newName.trim());
                }
            }

            if (task.isCancelRequested()) {
                task.setStatus(UploadStatus.CANCELLED);
                task.setErrorSummary("用户取消");
                notifyListeners(task);
                return;
            }

            task.setStatus(UploadStatus.UPLOADING);
            task.setTransferredBytes(0L);
            notifyListeners(task);

            final long[] lastNotifyTime = {0L};
            gateway.uploadFile(localFile, task.getTargetFullPath(),
                    task.getCancelFlag(),
                    bytes -> {
                        task.setTransferredBytes(bytes);
                        long now = System.currentTimeMillis();
                        if (now - lastNotifyTime[0] >= 80 || bytes >= task.getTotalBytes()) {
                            lastNotifyTime[0] = now;
                            notifyListeners(task);
                        }
                    });

            task.setTransferredBytes(task.getTotalBytes());
            task.setStatus(UploadStatus.COMPLETED);
            task.setErrorSummary("");
            notifyListeners(task);
            log.info("Uploaded {} to {}", localFile.getFileName(), task.getTargetFullPath());
        } catch (CancellationException e) {
            task.setStatus(UploadStatus.CANCELLED);
            task.setErrorSummary("上传已取消");
            notifyListeners(task);
        } catch (SftpException e) {
            failTask(task, task.getTargetFileName() + " → " + task.getTargetFullPath() + "：" + e.getUserMessage());
        } catch (Exception e) {
            failTask(task, task.getTargetFileName() + " → " + task.getTargetFullPath() + "：上传失败（" + e.getMessage() + "）");
        } finally {
            currentRunningTask = null;
        }
    }

    private ConflictDecision resolveConflict(UploadTask task) {
        if (conflictResolver == null) {
            return ConflictDecision.skip();
        }
        return conflictResolver.apply(task, suggestRenamedFileName(task.getTargetFileName()));
    }

    public static String suggestRenamedFileName(String original) {
        int dot = original.lastIndexOf('.');
        if (dot > 0) {
            return original.substring(0, dot) + " (1)" + original.substring(dot);
        }
        return original + " (1)";
    }

    private void failTask(UploadTask task, String reason) {
        task.setStatus(UploadStatus.FAILED);
        task.setErrorSummary(reason);
        notifyListeners(task);
        log.warn("Upload failed: {}", reason);
    }

    private void notifyListeners(UploadTask task) {
        for (Consumer<UploadTask> listener : taskListeners) {
            listener.accept(task);
        }
    }
}
