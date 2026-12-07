package com.opsassistant.infrastructure.sftp;

import com.opsassistant.domain.server.RemoteFileEntry;
import com.opsassistant.domain.server.ServerProfile;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.LongConsumer;

public interface SftpGateway extends AutoCloseable {
    void connect(ServerProfile profile, String password, String passphrase, HostKeyPromptCallback callback);

    void disconnect();

    boolean isConnected();

    String resolveInitialDirectory(String preferredDir);

    List<RemoteFileEntry> listDirectory(String remotePath);

    void createDirectory(String remotePath);

    boolean exists(String remotePath);

    boolean isDirectoryWritable(String remoteDir);

    void uploadFile(Path localFile, String remoteFullPath, AtomicBoolean cancelFlag, LongConsumer bytesTransferredCallback);

    void downloadFile(String remoteFullPath, Path localFile, AtomicBoolean cancelFlag, LongConsumer bytesTransferredCallback);

    void deleteFile(String remoteFullPath);

    SshShellSession openShellSession(Consumer<String> onOutput, Consumer<String> onClosed);

    String executeReadOnlyCommand(String command, Duration timeout);

    @Override
    default void close() {
        disconnect();
    }
}
