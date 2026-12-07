package com.opsassistant.infrastructure.security;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Secret store for SSH session credentials (memory-only) and AI API keys
 * (loaded into memory and optionally backed by an AES-256-GCM encrypted LocalSecretVault).
 * Never writes plaintext secrets to SQLite, plain config files, or logs.
 */
public class SessionSecretStore {
    private final Map<String, char[]> serverPasswords = new ConcurrentHashMap<>();
    private final Map<String, char[]> serverPassphrases = new ConcurrentHashMap<>();
    private final Map<String, char[]> aiApiKeys = new ConcurrentHashMap<>();
    private final LocalSecretVault aiKeyVault;

    public SessionSecretStore() {
        this(null);
    }

    public SessionSecretStore(LocalSecretVault aiKeyVault) {
        this.aiKeyVault = aiKeyVault;
        if (this.aiKeyVault != null) {
            Map<String, String> persisted = this.aiKeyVault.loadAll();
            for (Map.Entry<String, String> entry : persisted.entrySet()) {
                putSecret(aiApiKeys, entry.getKey(), entry.getValue());
            }
        }
    }

    public void putServerPassword(String serverId, String password) {
        putSecret(serverPasswords, serverId, password);
    }

    public Optional<String> getServerPassword(String serverId) {
        return getSecret(serverPasswords, serverId);
    }

    public void clearServerPassword(String serverId) {
        clearSecret(serverPasswords, serverId);
    }

    public void putServerPassphrase(String serverId, String passphrase) {
        putSecret(serverPassphrases, serverId, passphrase);
    }

    public Optional<String> getServerPassphrase(String serverId) {
        return getSecret(serverPassphrases, serverId);
    }

    public void clearServerSecrets(String serverId) {
        clearSecret(serverPasswords, serverId);
        clearSecret(serverPassphrases, serverId);
    }

    public void putAiApiKey(String providerId, String apiKey) {
        putSecret(aiApiKeys, providerId, apiKey);
        persistAiKeysIfEnabled();
    }

    public Optional<String> getAiApiKey(String providerId) {
        return getSecret(aiApiKeys, providerId);
    }

    public boolean hasAiApiKey(String providerId) {
        char[] val = providerId == null ? null : aiApiKeys.get(providerId);
        return val != null && val.length > 0;
    }

    public void clearAiApiKey(String providerId) {
        clearSecret(aiApiKeys, providerId);
        persistAiKeysIfEnabled();
    }

    /**
     * Clears in-memory secrets only (used on normal exit while preserving encrypted AI keys on disk).
     */
    public void clearAll() {
        clearMap(serverPasswords);
        clearMap(serverPassphrases);
        clearMap(aiApiKeys);
    }

    /**
     * Clears in-memory secrets AND deletes the encrypted local AI key vault (used on "wipe all local data").
     */
    public void clearAndWipeVault() {
        clearAll();
        if (aiKeyVault != null) {
            aiKeyVault.deleteVault();
        }
    }

    private void persistAiKeysIfEnabled() {
        if (aiKeyVault == null) return;
        Map<String, String> snapshot = new LinkedHashMap<>();
        for (Map.Entry<String, char[]> entry : aiApiKeys.entrySet()) {
            if (entry.getValue() != null && entry.getValue().length > 0) {
                snapshot.put(entry.getKey(), new String(entry.getValue()));
            }
        }
        aiKeyVault.saveAll(snapshot);
    }

    private void putSecret(Map<String, char[]> map, String key, String value) {
        if (key == null) return;
        clearSecret(map, key);
        if (value != null && !value.isEmpty()) {
            map.put(key, value.toCharArray());
        }
    }

    private Optional<String> getSecret(Map<String, char[]> map, String key) {
        if (key == null) return Optional.empty();
        char[] chars = map.get(key);
        if (chars == null || chars.length == 0) {
            return Optional.empty();
        }
        return Optional.of(new String(chars));
    }

    private void clearSecret(Map<String, char[]> map, String key) {
        if (key == null) return;
        char[] old = map.remove(key);
        if (old != null) {
            Arrays.fill(old, '\0');
        }
    }

    private void clearMap(Map<String, char[]> map) {
        for (char[] val : map.values()) {
            if (val != null) {
                Arrays.fill(val, '\0');
            }
        }
        map.clear();
    }
}
