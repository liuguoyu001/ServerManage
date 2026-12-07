-- Schema version tracking
CREATE TABLE IF NOT EXISTS schema_version (
    version INTEGER PRIMARY KEY,
    description TEXT NOT NULL,
    applied_at TEXT NOT NULL
);

-- Server connection profiles (NO passwords or passphrases stored)
CREATE TABLE IF NOT EXISTS server_profile (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    host TEXT NOT NULL,
    port INTEGER NOT NULL DEFAULT 22,
    username TEXT NOT NULL,
    auth_type TEXT NOT NULL,
    private_key_path TEXT,
    host_key_algorithm TEXT,
    host_key_fingerprint TEXT,
    default_remote_dir TEXT,
    notes TEXT,
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL
);

-- AI provider profiles (NO API keys stored)
CREATE TABLE IF NOT EXISTS ai_provider_profile (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    provider_type TEXT NOT NULL,
    chat_base_url TEXT,
    chat_model TEXT,
    embedding_base_url TEXT,
    embedding_model TEXT,
    extra_headers_json TEXT,
    timeout_seconds INTEGER NOT NULL DEFAULT 60,
    chat_enabled INTEGER NOT NULL DEFAULT 1,
    embedding_enabled INTEGER NOT NULL DEFAULT 0,
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL
);

-- Personal upgrade knowledge base entries
CREATE TABLE IF NOT EXISTS knowledge_entry (
    id TEXT PRIMARY KEY,
    title TEXT NOT NULL,
    app_name TEXT NOT NULL,
    server_tags TEXT NOT NULL DEFAULT '[]',
    applicable_version TEXT,
    status TEXT NOT NULL DEFAULT 'DRAFT',
    content_markdown TEXT NOT NULL,
    source TEXT NOT NULL DEFAULT 'MANUAL',
    notes TEXT,
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL,
    last_verified_at TEXT
);

CREATE INDEX IF NOT EXISTS idx_knowledge_entry_app_name ON knowledge_entry(app_name);
CREATE INDEX IF NOT EXISTS idx_knowledge_entry_status ON knowledge_entry(status);

-- Knowledge chunks and local embeddings
CREATE TABLE IF NOT EXISTS knowledge_chunk (
    id TEXT PRIMARY KEY,
    entry_id TEXT NOT NULL,
    chunk_index INTEGER NOT NULL,
    section_title TEXT NOT NULL DEFAULT '',
    content TEXT NOT NULL,
    char_offset INTEGER NOT NULL DEFAULT 0,
    embedding_blob BLOB,
    embedding_provider_id TEXT,
    embedding_model TEXT,
    embedding_dim INTEGER,
    updated_at TEXT NOT NULL,
    FOREIGN KEY (entry_id) REFERENCES knowledge_entry(id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_knowledge_chunk_entry_id ON knowledge_chunk(entry_id);

-- Non-sensitive application settings
CREATE TABLE IF NOT EXISTS app_setting (
    key TEXT PRIMARY KEY,
    value TEXT NOT NULL
);
