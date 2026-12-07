package com.opsassistant.infrastructure.persistence;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;

public class SchemaMigrator {
    private static final Logger log = LoggerFactory.getLogger(SchemaMigrator.class);

    private record Migration(int version, String description, String resourcePath) {}

    private static final List<Migration> MIGRATIONS = List.of(
            new Migration(1, "Initial schema", "/db/migration/V1__init.sql")
    );

    private final DatabaseManager dbManager;

    public SchemaMigrator(DatabaseManager dbManager) {
        this.dbManager = dbManager;
    }

    public void migrate() {
        try (Connection conn = dbManager.openConnection()) {
            ensureVersionTable(conn);
            int currentVersion = getCurrentVersion(conn);
            for (Migration m : MIGRATIONS) {
                if (m.version() > currentVersion) {
                    applyMigration(conn, m);
                }
            }
        } catch (SQLException | IOException e) {
            throw new IllegalStateException("数据库迁移失败: " + e.getMessage(), e);
        }
    }

    private void ensureVersionTable(Connection conn) throws SQLException {
        try (Statement stmt = conn.createStatement()) {
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS schema_version (
                        version INTEGER PRIMARY KEY,
                        description TEXT NOT NULL,
                        applied_at TEXT NOT NULL
                    )
                    """);
        }
    }

    public int getCurrentVersion(Connection conn) throws SQLException {
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT COALESCE(MAX(version), 0) FROM schema_version")) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }

    private void applyMigration(Connection conn, Migration migration) throws SQLException, IOException {
        String sql = readResource(migration.resourcePath());
        conn.setAutoCommit(false);
        try {
            for (String statement : splitSqlStatements(sql)) {
                if (!statement.isBlank()) {
                    try (Statement stmt = conn.createStatement()) {
                        stmt.execute(statement);
                    }
                }
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO schema_version(version, description, applied_at) VALUES (?, ?, ?)")) {
                ps.setInt(1, migration.version());
                ps.setString(2, migration.description());
                ps.setString(3, Instant.now().toString());
                ps.executeUpdate();
            }
            conn.commit();
            log.info("Applied DB migration V{}: {}", migration.version(), migration.description());
        } catch (SQLException e) {
            conn.rollback();
            throw e;
        } finally {
            conn.setAutoCommit(true);
        }
    }

    private String readResource(String path) throws IOException {
        try (InputStream in = getClass().getResourceAsStream(path)) {
            if (in == null) {
                throw new IOException("Migration resource not found: " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private List<String> splitSqlStatements(String sql) {
        StringBuilder cleaned = new StringBuilder();
        for (String line : sql.split("\\R")) {
            String trimmed = line.trim();
            if (!trimmed.startsWith("--")) {
                cleaned.append(line).append('\n');
            }
        }
        return List.of(cleaned.toString().split(";"));
    }
}
