package com.hrp.platform.integrations;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * AES-256-GCM envelope for credentials at rest (connector secrets, AI provider keys).
 * The master key comes from the environment / secret manager and is never stored in the database.
 * Format: base64(version byte | 12-byte IV | ciphertext+tag).
 */
@Component
public class SecretCipher {

    private static final byte FORMAT_VERSION = 1;
    private static final SecureRandom RANDOM = new SecureRandom();
    private final SecretKeySpec key;

    public SecretCipher(@Value("${hrp.crypto.master-key:}") String masterKeyBase64) {
        if (masterKeyBase64 == null || masterKeyBase64.isBlank()) {
            this.key = null;
        } else {
            byte[] raw = Base64.getDecoder().decode(masterKeyBase64);
            if (raw.length != 32) throw new IllegalStateException("SECRETS_MASTER_KEY must decode to exactly 32 bytes");
            this.key = new SecretKeySpec(raw, "AES");
        }
    }

    public boolean available() {
        return key != null;
    }

    public String encrypt(String plaintext) {
        requireKey();
        try {
            byte[] iv = new byte[12];
            RANDOM.nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
            byte[] ct = c.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            ByteBuffer buf = ByteBuffer.allocate(1 + iv.length + ct.length).put(FORMAT_VERSION).put(iv).put(ct);
            return Base64.getEncoder().encodeToString(buf.array());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Encryption failed", e);
        }
    }

    public String decrypt(String encoded) {
        requireKey();
        try {
            ByteBuffer buf = ByteBuffer.wrap(Base64.getDecoder().decode(encoded));
            if (buf.get() != FORMAT_VERSION) throw new IllegalStateException("Unsupported secret format");
            byte[] iv = new byte[12];
            buf.get(iv);
            byte[] ct = new byte[buf.remaining()];
            buf.get(ct);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
            return new String(c.doFinal(ct), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Decryption failed (wrong master key or tampered value)");
        }
    }

    private void requireKey() {
        if (key == null) throw new IllegalStateException("SECRETS_MASTER_KEY is not configured; credentials cannot be stored");
    }
}
