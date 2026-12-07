package com.opsassistant.infrastructure.sftp;

public interface SshShellSession extends AutoCloseable {
    void sendCommand(String commandLine);

    void sendRaw(byte[] bytes);

    void sendInterrupt();

    boolean isOpen();

    @Override
    void close();
}
