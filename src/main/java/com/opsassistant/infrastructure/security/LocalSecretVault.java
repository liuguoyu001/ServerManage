package com.opsassistant.infrastructure.security;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Local encrypted vault for persisting AI API keys across restarts without storing plaintext in SQLite or logs.
 * Uses AES-256-GCM with a random salt and IV per write, bound to the local user account & data directory.
 */
public class LocalSecretVault {
    private static final Logger log = LoggerFactory.getLogger(LocalSecretVault.class);
    private static final byte[] MAGIC = {'O', 'K', 'V', '1'};
    private static final int SALT_LEN = 16;
    private static final int IV_LEN = 12;
    private static final int GCM_TAG_BITS = 128;
    private static final int PBKDF2_ITERATIONS = 65_536;
    private static final TypeReference<LinkedHashMap<String, String>> MAP_TYPE = new TypeReference<>() {};

    private final Path vaultFile;
    private final ObjectMapper objectMapper;
    private final SecureRandom secureRandom = new SecureRandom();

    public LocalSecretVault(Path vaultFile, ObjectMapper objectMapper) {
        this.vaultFile = vaultFile;
        this.objectMapper = objectMapper;
    }

    public synchronized Map<String, String> loadAll() {
        if (!Files.exists(vaultFile)) {
            return Collections.emptyMap();
        }
        try {
            byte[] raw = Files.readAllBytes(vaultFile);
            if (raw.length < MAGIC.length + SALT_LEN + IV_LEN + 16) {
                return Collections.emptyMap();
            }
            for (int i = 0; i < MAGIC.length; i++) {
                if (raw[i] != MAGIC[i]) {
                    log.warn("Invalid vault header, ignoring {}", vaultFile);
                    return Collections.emptyMap();
                }
            }
            ByteBuffer buf = ByteBuffer.wrap(raw);
            buf.position(MAGIC.length);
            byte[] salt = new byte[SALT_LEN];
            buf.get(salt);
            byte[] iv = new byte[IV_LEN];
            buf.get(iv);
            byte[] ciphertext = new byte[buf.remaining()];
            buf.get(ciphertext);

            SecretKey key = deriveKey(salt);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] plain = cipher.doFinal(ciphertext);
            try {
                Map<String, String> map = objectMapper.readValue(plain, MAP_TYPE);
                return map == null ? Collections.emptyMap() : map;
            } finally {
                Arrays.fill(plain, (byte) 0);
            }
        } catch (Exception e) {
            log.warn("Failed to decrypt local secret vault (starting fresh): {}", e.getClass().getSimpleName());
            return Collections.emptyMap();
        }
    }

    public synchronized void saveAll(Map<String, String> secrets) {
        try {
            if (secrets == null || secrets.isEmpty()) {
                Files.deleteIfExists(vaultFile);
                return;
            }
            if (vaultFile.getParent() != null) {
                Files.createDirectories(vaultFile.getParent());
            }
            byte[] plain = objectMapper.writeValueAsBytes(secrets);
            try {
                byte[] salt = new byte[SALT_LEN];
                byte[] iv = new byte[IV_LEN];
                secureRandom.nextBytes(salt);
                secureRandom.nextBytes(iv);

                SecretKey key = deriveKey(salt);
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
                byte[] ciphertext = cipher.doFinal(plain);

                ByteBuffer out = ByteBuffer.allocate(MAGIC.length + SALT_LEN + IV_LEN + ciphertext.length);
                out.put(MAGIC);
                out.put(salt);
                out.put(iv);
                out.put(ciphertext);
                Files.write(vaultFile, out.array());
            } finally {
                Arrays.fill(plain, (byte) 0);
            }
        } catch (Exception e) {
            throw new IllegalStateException("本地加密保存 API Key 失败：" + e.getMessage(), e);
        }
    }

    public synchronized void deleteVault() {
        try {
            Files.deleteIfExists(vaultFile);
        } catch (IOException e) {
            log.warn("Failed to delete vault file: {}", e.getMessage());
        }
    }

    public Path getVaultFile() {
        return vaultFile;
    }

    private SecretKey deriveKey(byte[] salt) throws Exception {
        String material = "OpsKnowledgeSftp-v1|"
                + System.getProperty("user.name", "local") + "|"
                + System.getProperty("user.home", "") + "|"
                + vaultFile.toAbsolutePath().normalize();
        char[] chars = material.toCharArray();
        try {
            PBEKeySpec spec = new PBEKeySpec(chars, salt, PBKDF2_ITERATIONS, 256);
            SecretKeyFactory skf = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            byte[] encoded = skf.generateSecret(spec).getEncoded();
            try {
                return new SecretKeySpec(encoded, "AES");
            } finally {
                Arrays.fill(encoded, (byte) 0);
            }
        } finally {
            Arrays.fill(chars, '\0');
        }
    }
}
