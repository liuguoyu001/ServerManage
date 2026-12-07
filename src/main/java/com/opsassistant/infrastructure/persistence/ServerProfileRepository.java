package com.opsassistant.infrastructure.persistence;

import com.opsassistant.domain.server.AuthType;
import com.opsassistant.domain.server.ServerProfile;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class ServerProfileRepository {
    private final DatabaseManager dbManager;

    public ServerProfileRepository(DatabaseManager dbManager) {
        this.dbManager = dbManager;
    }

    public List<ServerProfile> findAll() {
        String sql = "SELECT * FROM server_profile ORDER BY updated_at DESC";
        List<ServerProfile> list = new ArrayList<>();
        try (Connection conn = dbManager.openConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                list.add(mapRow(rs));
            }
            return list;
        } catch (SQLException e) {
            throw new IllegalStateException("查询服务器配置失败: " + e.getMessage(), e);
        }
    }

    public Optional<ServerProfile> findById(String id) {
        String sql = "SELECT * FROM server_profile WHERE id = ?";
        try (Connection conn = dbManager.openConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
            }
        } catch (SQLException e) {
            throw new IllegalStateException("查询服务器配置失败: " + e.getMessage(), e);
        }
    }

    public void save(ServerProfile profile) {
        Instant now = Instant.now();
        if (profile.getCreatedAt() == null) {
            profile.setCreatedAt(now);
        }
        profile.setUpdatedAt(now);

        String sql = """
                INSERT INTO server_profile (
                    id, name, host, port, username, auth_type, private_key_path,
                    host_key_algorithm, host_key_fingerprint, default_remote_dir, notes,
                    created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(id) DO UPDATE SET
                    name = excluded.name,
                    host = excluded.host,
                    port = excluded.port,
                    username = excluded.username,
                    auth_type = excluded.auth_type,
                    private_key_path = excluded.private_key_path,
                    host_key_algorithm = excluded.host_key_algorithm,
                    host_key_fingerprint = excluded.host_key_fingerprint,
                    default_remote_dir = excluded.default_remote_dir,
                    notes = excluded.notes,
                    updated_at = excluded.updated_at
                """;
        try (Connection conn = dbManager.openConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, profile.getId());
            ps.setString(2, profile.getName());
            ps.setString(3, profile.getHost());
            ps.setInt(4, profile.getPort());
            ps.setString(5, profile.getUsername());
            ps.setString(6, profile.getAuthType().name());
            ps.setString(7, profile.getPrivateKeyPath());
            ps.setString(8, profile.getHostKeyAlgorithm());
            ps.setString(9, profile.getHostKeyFingerprint());
            ps.setString(10, profile.getDefaultRemoteDir());
            ps.setString(11, profile.getNotes());
            ps.setString(12, profile.getCreatedAt().toString());
            ps.setString(13, profile.getUpdatedAt().toString());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("保存服务器配置失败: " + e.getMessage(), e);
        }
    }

    public void updateHostKeyFingerprint(String serverId, String algorithm, String fingerprint) {
        String sql = "UPDATE server_profile SET host_key_algorithm = ?, host_key_fingerprint = ?, updated_at = ? WHERE id = ?";
        try (Connection conn = dbManager.openConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, algorithm);
            ps.setString(2, fingerprint);
            ps.setString(3, Instant.now().toString());
            ps.setString(4, serverId);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("更新主机指纹失败: " + e.getMessage(), e);
        }
    }

    public void deleteById(String id) {
        try (Connection conn = dbManager.openConnection();
             PreparedStatement ps = conn.prepareStatement("DELETE FROM server_profile WHERE id = ?")) {
            ps.setString(1, id);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("删除服务器配置失败: " + e.getMessage(), e);
        }
    }

    private ServerProfile mapRow(ResultSet rs) throws SQLException {
        ServerProfile p = new ServerProfile();
        p.setId(rs.getString("id"));
        p.setName(rs.getString("name"));
        p.setHost(rs.getString("host"));
        p.setPort(rs.getInt("port"));
        p.setUsername(rs.getString("username"));
        p.setAuthType(AuthType.valueOf(rs.getString("auth_type")));
        p.setPrivateKeyPath(rs.getString("private_key_path"));
        p.setHostKeyAlgorithm(rs.getString("host_key_algorithm"));
        p.setHostKeyFingerprint(rs.getString("host_key_fingerprint"));
        p.setDefaultRemoteDir(rs.getString("default_remote_dir"));
        p.setNotes(rs.getString("notes"));
        p.setCreatedAt(Instant.parse(rs.getString("created_at")));
        p.setUpdatedAt(Instant.parse(rs.getString("updated_at")));
        return p;
    }
}
