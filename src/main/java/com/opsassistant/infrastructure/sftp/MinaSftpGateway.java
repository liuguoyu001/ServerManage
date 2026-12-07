package com.opsassistant.infrastructure.sftp;

import com.opsassistant.domain.server.AuthType;
import com.opsassistant.domain.server.HostKeyInfo;
import com.opsassistant.domain.server.RemoteFileEntry;
import com.opsassistant.domain.server.ServerProfile;
import com.opsassistant.infrastructure.security.LogSanitizer;
import org.apache.sshd.client.SshClient;
import org.apache.sshd.client.channel.ChannelExec;
import org.apache.sshd.client.channel.ChannelShell;
import org.apache.sshd.client.channel.ClientChannelEvent;
import org.apache.sshd.client.keyverifier.ServerKeyVerifier;
import org.apache.sshd.client.session.ClientSession;
import org.apache.sshd.common.SshException;
import org.apache.sshd.common.channel.PtyMode;
import org.apache.sshd.common.config.keys.FilePasswordProvider;
import org.apache.sshd.common.config.keys.KeyUtils;
import org.apache.sshd.common.digest.BuiltinDigests;
import org.apache.sshd.common.util.security.SecurityUtils;
import org.apache.sshd.sftp.client.SftpClient;
import org.apache.sshd.sftp.client.SftpClientFactory;
import org.apache.sshd.sftp.common.SftpConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.ConnectException;
import java.net.SocketAddress;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.PublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.LongConsumer;

public class MinaSftpGateway implements SftpGateway {
    private static final Logger log = LoggerFactory.getLogger(MinaSftpGateway.class);
    private static final int STREAM_BUFFER_SIZE = 64 * 1024;
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(15);
    private static final Duration AUTH_TIMEOUT = Duration.ofSeconds(15);

    private final Object sftpLock = new Object();
    private volatile SshClient sshClient;
    private volatile ClientSession session;
    private volatile SftpClient sftpClient;

    @Override
    public void connect(ServerProfile profile, String password, String passphrase, HostKeyPromptCallback callback) {
        synchronized (sftpLock) {
            disconnect();

            AtomicReference<SftpException> hostKeyFailure = new AtomicReference<>();
            AtomicReference<HostKeyInfo> acceptedUnknownKey = new AtomicReference<>();

            SshClient client = SshClient.setUpDefaultClient();
            client.setServerKeyVerifier(new ServerKeyVerifier() {
                @Override
                public boolean verifyServerKey(ClientSession clientSession, SocketAddress remoteAddress, PublicKey serverKey) {
                    String algorithm = KeyUtils.getKeyType(serverKey);
                    String fingerprint = KeyUtils.getFingerPrint(BuiltinDigests.sha256, serverKey);
                    String expected = profile.getHostKeyFingerprint();
                    HostKeyInfo info = new HostKeyInfo(profile.getHost(), profile.getPort(), algorithm, fingerprint, expected);

                    if (expected == null || expected.isBlank()) {
                        boolean trusted = callback != null && callback.confirmUnknownHostKey(info);
                        if (!trusted) {
                            hostKeyFailure.set(new SftpException(
                                    SftpException.ErrorKind.HOST_KEY_REJECTED,
                                    "已取消连接：未信任目标主机指纹（" + fingerprint + "）",
                                    "User rejected unknown host key: " + algorithm + " " + fingerprint));
                            return false;
                        }
                        acceptedUnknownKey.set(info);
                        return true;
                    }

                    if (!expected.equals(fingerprint)) {
                        if (callback != null) {
                            callback.onHostKeyMismatch(info);
                        }
                        hostKeyFailure.set(new SftpException(
                                SftpException.ErrorKind.HOST_KEY_MISMATCH,
                                "安全警告：主机指纹已发生变化，连接已被阻止！期望 " + expected + "，实际 " + fingerprint,
                                "Host key mismatch for " + profile.getHost() + ":" + profile.getPort()));
                        return false;
                    }
                    return true;
                }
            });

            try {
                client.start();
                ClientSession clientSession = client.connect(profile.getUsername(), profile.getHost(), profile.getPort())
                        .verify(CONNECT_TIMEOUT)
                        .getSession();

                if (profile.getAuthType() == AuthType.PASSWORD) {
                    if (password == null || password.isEmpty()) {
                        throw new SftpException(SftpException.ErrorKind.AUTH_FAILED,
                                "请输入服务器登录密码。", "Empty password");
                    }
                    clientSession.addPasswordIdentity(password);
                } else {
                    loadPrivateKeyIdentities(clientSession, profile.getPrivateKeyPath(), passphrase);
                }

                clientSession.auth().verify(AUTH_TIMEOUT);

                if (acceptedUnknownKey.get() != null && callback != null) {
                    callback.onHostKeyAccepted(acceptedUnknownKey.get());
                }

                SftpClient sftp = SftpClientFactory.instance().createSftpClient(clientSession);
                this.sshClient = client;
                this.session = clientSession;
                this.sftpClient = sftp;
                log.info("SFTP connected to {}@{}:{}", profile.getUsername(), profile.getHost(), profile.getPort());
            } catch (SftpException e) {
                safeClose(client, null, null);
                throw e;
            } catch (Exception e) {
                safeClose(client, null, null);
                if (hostKeyFailure.get() != null) {
                    throw hostKeyFailure.get();
                }
                throw translateConnectException(e, profile, password, passphrase);
            }
        }
    }

    private void loadPrivateKeyIdentities(ClientSession clientSession, String keyPathStr, String passphrase) {
        if (keyPathStr == null || keyPathStr.isBlank()) {
            throw new SftpException(SftpException.ErrorKind.PRIVATE_KEY_INVALID,
                    "未指定私钥文件路径。", "Missing privateKeyPath");
        }
        Path keyPath = Path.of(keyPathStr);
        if (!Files.exists(keyPath) || !Files.isRegularFile(keyPath) || !Files.isReadable(keyPath)) {
            throw new SftpException(SftpException.ErrorKind.PRIVATE_KEY_INVALID,
                    "私钥文件不存在或不可读：" + keyPathStr, "Unreadable key file");
        }
        try {
            FilePasswordProvider passwordProvider = (passphrase != null && !passphrase.isEmpty())
                    ? FilePasswordProvider.of(passphrase)
                    : FilePasswordProvider.EMPTY;
            Iterable<KeyPair> keyPairs = SecurityUtils.loadKeyPairIdentities(
                    clientSession,
                    org.apache.sshd.common.NamedResource.ofName(keyPath.toString()),
                    Files.newInputStream(keyPath),
                    passwordProvider);
            boolean added = false;
            if (keyPairs != null) {
                for (KeyPair kp : keyPairs) {
                    clientSession.addPublicKeyIdentity(kp);
                    added = true;
                }
            }
            if (!added) {
                throw new SftpException(SftpException.ErrorKind.PRIVATE_KEY_INVALID,
                        "无法从私钥文件解析出有效密钥，请检查密钥格式或私钥口令。", "No keypairs loaded");
            }
        } catch (SftpException e) {
            throw e;
        } catch (Exception e) {
            throw new SftpException(SftpException.ErrorKind.PRIVATE_KEY_INVALID,
                    "加载私钥失败，请检查私钥格式或口令是否正确。",
                    LogSanitizer.sanitize(e.getMessage(), passphrase), e);
        }
    }

    @Override
    public void disconnect() {
        SshClient c = this.sshClient;
        ClientSession s = this.session;
        SftpClient sftp = this.sftpClient;
        this.sftpClient = null;
        this.session = null;
        this.sshClient = null;
        safeClose(c, s, sftp);
    }

    /**
     * Lock-free connection state check so JavaFX UI thread never blocks on active SFTP I/O.
     */
    @Override
    public boolean isConnected() {
        SftpClient sftp = this.sftpClient;
        ClientSession sess = this.session;
        return sftp != null && sftp.isOpen() && sess != null && sess.isOpen();
    }

    @Override
    public String resolveInitialDirectory(String preferredDir) {
        synchronized (sftpLock) {
            ensureConnected();
            if (preferredDir != null && !preferredDir.isBlank()) {
                try {
                    String canonical = sftpClient.canonicalPath(preferredDir.trim());
                    SftpClient.Attributes attrs = sftpClient.stat(canonical);
                    if (attrs != null && attrs.isDirectory()) {
                        return canonical;
                    }
                } catch (IOException ignored) {
                    // Fall back to user's home directory
                }
            }
            try {
                return sftpClient.canonicalPath(".");
            } catch (IOException e) {
                return "/";
            }
        }
    }

    @Override
    public List<RemoteFileEntry> listDirectory(String remotePath) {
        synchronized (sftpLock) {
            ensureConnected();
            String target = (remotePath == null || remotePath.isBlank()) ? "/" : remotePath.trim();
            try {
                // Skip redundant canonicalPath round-trip when target is already a clean absolute POSIX path
                String canonical = isNormalizedAbsolutePath(target) ? target : sftpClient.canonicalPath(target);
                List<RemoteFileEntry> entries = new ArrayList<>();
                for (SftpClient.DirEntry entry : sftpClient.readDir(canonical)) {
                    String name = entry.getFilename();
                    if (".".equals(name) || "..".equals(name)) {
                        continue;
                    }
                    SftpClient.Attributes attrs = entry.getAttributes();
                    boolean isDir = attrs != null && attrs.isDirectory();
                    long size = attrs != null ? attrs.getSize() : 0L;
                    Instant mtime = (attrs != null && attrs.getModifyTime() != null)
                            ? attrs.getModifyTime().toInstant()
                            : Instant.EPOCH;
                    String perms = formatPermissions(attrs);
                    String fullPath = "/".equals(canonical) ? "/" + name : canonical + "/" + name;
                    entries.add(new RemoteFileEntry(name, fullPath, isDir, size, mtime, perms));
                }
                entries.sort(Comparator.comparing(RemoteFileEntry::directory).reversed()
                        .thenComparing(RemoteFileEntry::name, String.CASE_INSENSITIVE_ORDER));
                return entries;
            } catch (org.apache.sshd.sftp.common.SftpException e) {
                throw translateSftpStatus(e, target);
            } catch (UncheckedIOException e) {
                if (e.getCause() instanceof org.apache.sshd.sftp.common.SftpException sftpEx) {
                    throw translateSftpStatus(sftpEx, target);
                }
                throw new SftpException(SftpException.ErrorKind.REMOTE_PATH_ERROR,
                        "读取远程目录失败：" + target, LogSanitizer.sanitize(e.getMessage()), e);
            } catch (IOException e) {
                throw new SftpException(SftpException.ErrorKind.REMOTE_PATH_ERROR,
                        "读取远程目录失败：" + target, LogSanitizer.sanitize(e.getMessage()), e);
            }
        }
    }

    private boolean isNormalizedAbsolutePath(String path) {
        if (!path.startsWith("/")) return false;
        if (path.length() > 1 && path.endsWith("/")) return false;
        return !path.contains("//") && !path.contains("/.") && !path.endsWith("/.");
    }

    @Override
    public void createDirectory(String remotePath) {
        synchronized (sftpLock) {
            ensureConnected();
            try {
                sftpClient.mkdir(remotePath);
            } catch (org.apache.sshd.sftp.common.SftpException e) {
                throw translateSftpStatus(e, remotePath);
            } catch (IOException e) {
                throw new SftpException(SftpException.ErrorKind.REMOTE_PATH_ERROR,
                        "新建远程目录失败：" + remotePath, LogSanitizer.sanitize(e.getMessage()), e);
            }
        }
    }

    @Override
    public boolean exists(String remotePath) {
        synchronized (sftpLock) {
            ensureConnected();
            try {
                sftpClient.stat(remotePath);
                return true;
            } catch (org.apache.sshd.sftp.common.SftpException e) {
                if (e.getStatus() == SftpConstants.SSH_FX_NO_SUCH_FILE) {
                    return false;
                }
                throw translateSftpStatus(e, remotePath);
            } catch (IOException e) {
                throw new SftpException(SftpException.ErrorKind.REMOTE_PATH_ERROR,
                        "检查远程路径失败：" + remotePath, LogSanitizer.sanitize(e.getMessage()), e);
            }
        }
    }

    @Override
    public boolean isDirectoryWritable(String remoteDir) {
        synchronized (sftpLock) {
            ensureConnected();
            try {
                SftpClient.Attributes attrs = sftpClient.stat(remoteDir);
                if (attrs == null || !attrs.isDirectory()) {
                    return false;
                }
                int perms = attrs.getPermissions();
                int rwx = perms & 0777;
                return rwx == 0 || (rwx & 0222) != 0;
            } catch (IOException e) {
                return false;
            }
        }
    }

    @Override
    public void uploadFile(Path localFile, String remoteFullPath,
                           AtomicBoolean cancelFlag, LongConsumer bytesTransferredCallback) {
        synchronized (sftpLock) {
            ensureConnected();
            if (!Files.exists(localFile) || !Files.isRegularFile(localFile) || !Files.isReadable(localFile)) {
                throw new SftpException(SftpException.ErrorKind.LOCAL_FILE_ERROR,
                        "本地文件不存在或不可读：" + localFile.getFileName(), localFile.toString());
            }

            byte[] buffer = new byte[STREAM_BUFFER_SIZE];
            long transferred = 0L;
            boolean cancelled = false;

            try (InputStream in = Files.newInputStream(localFile);
                 OutputStream out = sftpClient.write(remoteFullPath,
                         EnumSet.of(SftpClient.OpenMode.Write, SftpClient.OpenMode.Create, SftpClient.OpenMode.Truncate))) {
                int read;
                while ((read = in.read(buffer)) != -1) {
                    if ((cancelFlag != null && cancelFlag.get()) || Thread.currentThread().isInterrupted()) {
                        cancelled = true;
                        break;
                    }
                    out.write(buffer, 0, read);
                    transferred += read;
                    if (bytesTransferredCallback != null) {
                        bytesTransferredCallback.accept(transferred);
                    }
                }
                if (!cancelled) {
                    out.flush();
                }
            } catch (org.apache.sshd.sftp.common.SftpException e) {
                throw translateSftpStatus(e, remoteFullPath);
            } catch (IOException e) {
                if (cancelFlag != null && cancelFlag.get()) {
                    cancelled = true;
                } else {
                    throw new SftpException(SftpException.ErrorKind.TRANSFER_INTERRUPTED,
                            "文件上传中断（" + localFile.getFileName() + " → " + remoteFullPath + "）：连接已断开或网络超时",
                            LogSanitizer.sanitize(e.getMessage()), e);
                }
            }

            if (cancelled) {
                try {
                    sftpClient.remove(remoteFullPath);
                } catch (Exception ignored) {
                    // Best effort cleanup of partial file
                }
                throw new CancellationException("上传已取消");
            }
        }
    }

    @Override
    public void downloadFile(String remoteFullPath, Path localFile,
                             AtomicBoolean cancelFlag, LongConsumer bytesTransferredCallback) {
        synchronized (sftpLock) {
            ensureConnected();
            if (localFile == null) {
                throw new SftpException(SftpException.ErrorKind.LOCAL_FILE_ERROR,
                        "未指定本地保存路径。", "Null localFile");
            }

            byte[] buffer = new byte[STREAM_BUFFER_SIZE];
            long transferred = 0L;
            boolean cancelled = false;

            try {
                SftpClient.Attributes attrs = sftpClient.stat(remoteFullPath);
                if (attrs != null && attrs.isDirectory()) {
                    throw new SftpException(SftpException.ErrorKind.REMOTE_PATH_ERROR,
                            "不支持直接下载文件夹，请选择单个文件：" + remoteFullPath, "Target is directory");
                }
                if (localFile.getParent() != null) {
                    Files.createDirectories(localFile.getParent());
                }
                try (InputStream in = sftpClient.read(remoteFullPath);
                     OutputStream out = Files.newOutputStream(localFile)) {
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        if ((cancelFlag != null && cancelFlag.get()) || Thread.currentThread().isInterrupted()) {
                            cancelled = true;
                            break;
                        }
                        out.write(buffer, 0, read);
                        transferred += read;
                        if (bytesTransferredCallback != null) {
                            bytesTransferredCallback.accept(transferred);
                        }
                    }
                    if (!cancelled) {
                        out.flush();
                    }
                }
            } catch (SftpException e) {
                throw e;
            } catch (org.apache.sshd.sftp.common.SftpException e) {
                throw translateSftpStatus(e, remoteFullPath);
            } catch (IOException e) {
                if (cancelFlag != null && cancelFlag.get()) {
                    cancelled = true;
                } else {
                    throw new SftpException(SftpException.ErrorKind.TRANSFER_INTERRUPTED,
                            "文件下载中断（" + remoteFullPath + "）：连接已断开或本地写入失败",
                            LogSanitizer.sanitize(e.getMessage()), e);
                }
            }

            if (cancelled) {
                try {
                    Files.deleteIfExists(localFile);
                } catch (Exception ignored) {}
                throw new CancellationException("下载已取消");
            }
        }
    }

    @Override
    public void deleteFile(String remoteFullPath) {
        synchronized (sftpLock) {
            ensureConnected();
            if (remoteFullPath == null || remoteFullPath.isBlank() || "/".equals(remoteFullPath.trim())) {
                throw new SftpException(SftpException.ErrorKind.REMOTE_PATH_ERROR,
                        "无效的远程文件路径。", "Invalid delete path");
            }
            try {
                SftpClient.Attributes attrs = sftpClient.stat(remoteFullPath);
                if (attrs != null && attrs.isDirectory()) {
                    throw new SftpException(SftpException.ErrorKind.REMOTE_PATH_ERROR,
                            "出于安全考虑，仅支持删除单个文件，不支持删除文件夹：" + remoteFullPath,
                            "Directory deletion blocked by policy");
                }
                sftpClient.remove(remoteFullPath);
                log.info("Deleted remote file: {}", remoteFullPath);
            } catch (SftpException e) {
                throw e;
            } catch (org.apache.sshd.sftp.common.SftpException e) {
                throw translateSftpStatus(e, remoteFullPath);
            } catch (IOException e) {
                throw new SftpException(SftpException.ErrorKind.REMOTE_PATH_ERROR,
                        "删除远程文件失败：" + remoteFullPath, LogSanitizer.sanitize(e.getMessage()), e);
            }
        }
    }

    @Override
    public SshShellSession openShellSession(Consumer<String> onOutput, Consumer<String> onClosed) {
        ClientSession activeSession;
        synchronized (this) {
            ensureConnected();
            activeSession = this.session;
        }

        try {
            ChannelShell channel = activeSession.createShellChannel();
            channel.setPtyType("xterm");
            channel.setPtyColumns(120);
            channel.setPtyLines(36);
            channel.setPtyModes(Map.of(PtyMode.ECHO, 1));
            channel.setRedirectErrorStream(true);
            channel.open().verify(CONNECT_TIMEOUT);

            OutputStream stdin = channel.getInvertedIn();
            InputStream stdout = channel.getInvertedOut();
            AtomicBoolean closedNotified = new AtomicBoolean(false);

            Runnable notifyClosed = () -> {
                if (closedNotified.compareAndSet(false, true) && onClosed != null) {
                    onClosed.accept("终端会话已关闭");
                }
            };

            Thread readerThread = new Thread(() -> {
                byte[] buf = new byte[4096];
                try {
                    int n;
                    while ((n = stdout.read(buf)) != -1) {
                        String raw = new String(buf, 0, n, StandardCharsets.UTF_8);
                        String clean = AnsiStripper.strip(raw);
                        if (!clean.isEmpty() && onOutput != null) {
                            onOutput.accept(clean);
                        }
                    }
                } catch (IOException ignored) {
                    // Expected when channel is closed
                } finally {
                    notifyClosed.run();
                }
            }, "ssh-shell-reader");
            readerThread.setDaemon(true);
            readerThread.start();

            return new SshShellSession() {
                @Override
                public synchronized void sendCommand(String commandLine) {
                    if (!isOpen()) {
                        throw new SftpException(SftpException.ErrorKind.NOT_CONNECTED,
                                "终端会话未打开或已断开，请重新打开终端。", "Shell channel closed");
                    }
                    try {
                        String payload = (commandLine == null ? "" : commandLine) + "\n";
                        stdin.write(payload.getBytes(StandardCharsets.UTF_8));
                        stdin.flush();
                    } catch (IOException e) {
                        close();
                        throw new SftpException(SftpException.ErrorKind.TRANSFER_INTERRUPTED,
                                "发送命令失败，SSH 会话可能已断开。", LogSanitizer.sanitize(e.getMessage()), e);
                    }
                }

                @Override
                public synchronized void sendRaw(byte[] bytes) {
                    if (!isOpen() || bytes == null || bytes.length == 0) return;
                    try {
                        stdin.write(bytes);
                        stdin.flush();
                    } catch (IOException e) {
                        close();
                    }
                }

                @Override
                public void sendInterrupt() {
                    sendRaw(new byte[]{0x03}); // Ctrl+C (ETX)
                }

                @Override
                public boolean isOpen() {
                    return channel.isOpen() && activeSession.isOpen();
                }

                @Override
                public void close() {
                    try { channel.close(); } catch (Exception ignored) {}
                    notifyClosed.run();
                }
            };
        } catch (SftpException e) {
            throw e;
        } catch (Exception e) {
            throw new SftpException(SftpException.ErrorKind.UNKNOWN,
                    "打开交互式 SSH 终端失败：" + e.getMessage(), LogSanitizer.sanitize(e.getMessage()), e);
        }
    }

    @Override
    public String executeReadOnlyCommand(String command, Duration timeout) {
        ClientSession activeSession = this.session;
        if (activeSession == null || !activeSession.isOpen()) {
            throw new SftpException(SftpException.ErrorKind.NOT_CONNECTED,
                    "当前未连接到任何 SSH 服务器，请先建立连接。", "Not connected");
        }
        Duration effectiveTimeout = (timeout == null || timeout.isNegative() || timeout.isZero())
                ? Duration.ofSeconds(5) : timeout;
        BoundedByteArrayOutputStream out = new BoundedByteArrayOutputStream(128 * 1024);
        BoundedByteArrayOutputStream err = new BoundedByteArrayOutputStream(16 * 1024);
        try (ChannelExec channel = activeSession.createExecChannel(command)) {
            channel.setOut(out);
            channel.setErr(err);
            channel.open().verify(effectiveTimeout);
            Set<ClientChannelEvent> events = channel.waitFor(EnumSet.of(ClientChannelEvent.CLOSED), effectiveTimeout);
            if (events.contains(ClientChannelEvent.TIMEOUT)) {
                throw new SftpException(SftpException.ErrorKind.TRANSFER_INTERRUPTED,
                        "读取服务器状态超时。", "Exec channel timed out after " + effectiveTimeout.toMillis() + "ms");
            }
            return out.toUtf8String();
        } catch (SftpException e) {
            throw e;
        } catch (Exception e) {
            throw new SftpException(SftpException.ErrorKind.UNKNOWN,
                    "读取服务器状态失败：" + e.getMessage(), LogSanitizer.sanitize(e.getMessage()), e);
        }
    }

    private static final class BoundedByteArrayOutputStream extends OutputStream {
        private final ByteArrayOutputStream delegate = new ByteArrayOutputStream(2048);
        private final int maxBytes;

        BoundedByteArrayOutputStream(int maxBytes) {
            this.maxBytes = maxBytes;
        }

        @Override
        public void write(int b) {
            if (delegate.size() < maxBytes) {
                delegate.write(b);
            }
        }

        @Override
        public void write(byte[] b, int off, int len) {
            int remaining = maxBytes - delegate.size();
            if (remaining > 0) {
                delegate.write(b, off, Math.min(len, remaining));
            }
        }

        String toUtf8String() {
            return delegate.toString(StandardCharsets.UTF_8);
        }
    }

    private void ensureConnected() {
        if (!isConnected()) {
            throw new SftpException(SftpException.ErrorKind.NOT_CONNECTED,
                    "当前未连接到任何 SFTP 服务器，请先建立连接。", "Not connected");
        }
    }

    private SftpException translateSftpStatus(org.apache.sshd.sftp.common.SftpException e, String path) {
        return switch (e.getStatus()) {
            case SftpConstants.SSH_FX_PERMISSION_DENIED -> new SftpException(
                    SftpException.ErrorKind.PERMISSION_DENIED,
                    "远程路径无操作权限：" + path, e.getMessage(), e);
            case SftpConstants.SSH_FX_NO_SUCH_FILE -> new SftpException(
                    SftpException.ErrorKind.REMOTE_PATH_ERROR,
                    "远程路径不存在：" + path, e.getMessage(), e);
            default -> new SftpException(
                    SftpException.ErrorKind.REMOTE_PATH_ERROR,
                    "远程 SFTP 操作失败（" + path + "）：" + e.getMessage(), e.getMessage(), e);
        };
    }

    private SftpException translateConnectException(Exception e, ServerProfile profile, String password, String passphrase) {
        String detail = LogSanitizer.sanitize(e.getMessage(), password, passphrase);
        Throwable root = rootCause(e);
        if (root instanceof UnknownHostException) {
            return new SftpException(SftpException.ErrorKind.HOST_UNREACHABLE,
                    "无法解析主机地址：" + profile.getHost(), detail, e);
        }
        if (root instanceof ConnectException) {
            return new SftpException(SftpException.ErrorKind.HOST_UNREACHABLE,
                    "无法连接到 " + profile.getHost() + ":" + profile.getPort() + "，请检查主机地址、端口和网络。", detail, e);
        }
        if (root instanceof SocketTimeoutException || (e.getMessage() != null && e.getMessage().toLowerCase().contains("timeout"))) {
            return new SftpException(SftpException.ErrorKind.HOST_UNREACHABLE,
                    "连接 " + profile.getHost() + ":" + profile.getPort() + " 超时。", detail, e);
        }
        if (e instanceof SshException || (e.getMessage() != null && e.getMessage().toLowerCase().contains("auth"))) {
            return new SftpException(SftpException.ErrorKind.AUTH_FAILED,
                    "SSH 认证失败，请检查用户名、密码或私钥及口令。", detail, e);
        }
        return new SftpException(SftpException.ErrorKind.UNKNOWN,
                "连接服务器失败：" + profile.getHost() + ":" + profile.getPort(), detail, e);
    }

    private Throwable rootCause(Throwable t) {
        Throwable curr = t;
        while (curr.getCause() != null && curr.getCause() != curr) {
            curr = curr.getCause();
        }
        return curr;
    }

    private String formatPermissions(SftpClient.Attributes attrs) {
        if (attrs == null) return "---------";
        int p = attrs.getPermissions();
        char[] c = new char[9];
        c[0] = (p & 0400) != 0 ? 'r' : '-';
        c[1] = (p & 0200) != 0 ? 'w' : '-';
        c[2] = (p & 0100) != 0 ? 'x' : '-';
        c[3] = (p & 0040) != 0 ? 'r' : '-';
        c[4] = (p & 0020) != 0 ? 'w' : '-';
        c[5] = (p & 0010) != 0 ? 'x' : '-';
        c[6] = (p & 0004) != 0 ? 'r' : '-';
        c[7] = (p & 0002) != 0 ? 'w' : '-';
        c[8] = (p & 0001) != 0 ? 'x' : '-';
        return new String(c);
    }

    private void safeClose(SshClient client, ClientSession sess, SftpClient sftp) {
        if (sftp != null) {
            try { sftp.close(); } catch (Exception ignored) {}
        }
        if (sess != null) {
            try { sess.close(); } catch (Exception ignored) {}
        }
        if (client != null) {
            try { client.stop(); } catch (Exception ignored) {}
        }
    }
}
