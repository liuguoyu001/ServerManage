package com.opsassistant.domain.server;

import java.time.Instant;
import java.util.UUID;

public class ServerProfile {
    private String id;
    private String name;
    private String host;
    private int port = 22;
    private String username;
    private AuthType authType = AuthType.PASSWORD;
    private String privateKeyPath;
    private String hostKeyAlgorithm;
    private String hostKeyFingerprint;
    private String defaultRemoteDir = "/";
    private String notes = "";
    private Instant createdAt;
    private Instant updatedAt;

    public ServerProfile() {
        this.id = UUID.randomUUID().toString();
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getHost() { return host; }
    public void setHost(String host) { this.host = host; }

    public int getPort() { return port; }
    public void setPort(int port) { this.port = port; }

    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }

    public AuthType getAuthType() { return authType; }
    public void setAuthType(AuthType authType) { this.authType = authType; }

    public String getPrivateKeyPath() { return privateKeyPath; }
    public void setPrivateKeyPath(String privateKeyPath) { this.privateKeyPath = privateKeyPath; }

    public String getHostKeyAlgorithm() { return hostKeyAlgorithm; }
    public void setHostKeyAlgorithm(String hostKeyAlgorithm) { this.hostKeyAlgorithm = hostKeyAlgorithm; }

    public String getHostKeyFingerprint() { return hostKeyFingerprint; }
    public void setHostKeyFingerprint(String hostKeyFingerprint) { this.hostKeyFingerprint = hostKeyFingerprint; }

    public String getDefaultRemoteDir() { return defaultRemoteDir; }
    public void setDefaultRemoteDir(String defaultRemoteDir) { this.defaultRemoteDir = defaultRemoteDir; }

    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }

    @Override
    public String toString() {
        return name + " (" + username + "@" + host + ":" + port + ")";
    }
}
