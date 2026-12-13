package com.trade101.infra.kiwoom.auth;

import com.trade101.domain.member.gateway.MemberCredentialProtection;
import com.trade101.infra.kiwoom.config.KiwoomProperties;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class EncryptedMemberCredentialProtection implements MemberCredentialProtection {
    private final Map<String, String> encryptionKeys;
    private final String fingerprintKey;
    private final String activeKeyId;
    private final KiwoomProperties properties;
    private final SecureRandom random = new SecureRandom();

    public EncryptedMemberCredentialProtection(KiwoomProperties properties,
            @Value("${trade101.member.encryption-key-id}") String keyId,
            @Value("${trade101.member.encryption-key}") String encryptionKey,
            @Value("${trade101.member.fingerprint-key}") String fingerprintKey,
            @Value("${TRADE101_MEMBER_PREVIOUS_ENCRYPTION_KEYS:}") String previousKeys) {
        this.properties = properties;
        this.activeKeyId = keyId;
        this.fingerprintKey = fingerprintKey;
        Map<String, String> keys = new HashMap<>();
        if (!previousKeys.isBlank()) {
            for (String entry : previousKeys.split(",")) {
                String[] parts = entry.split(":", 2);
                if (parts.length != 2 || keys.putIfAbsent(parts[0], parts[1]) != null) {
                    throw new IllegalStateException("Invalid member encryption key ring");
                }
            }
        }
        keys.put(keyId, encryptionKey);
        this.encryptionKeys = Map.copyOf(keys);
    }

    @Override
    public byte[] fingerprint(String appKey) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key(fingerprintKey, "HmacSHA256", "TRADE101_MEMBER_FINGERPRINT_KEY"));
            return mac.doFinal(appKey.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Member key fingerprint failed");
        }
    }

    @Override
    public boolean conflictsWithService(String appKey) {
        return MessageDigest.isEqual(fingerprint(appKey), fingerprint(properties.getAppKey()));
    }

    @Override
    public ProtectedKeys protect(long memberId, Keys keys) {
        byte[] app = keys.appKey().getBytes(StandardCharsets.UTF_8);
        byte[] secret = keys.secretKey().getBytes(StandardCharsets.UTF_8);
        byte[] clear = ByteBuffer.allocate(Integer.BYTES + app.length + secret.length)
                .putInt(app.length).put(app).put(secret).array();
        byte[] nonce = new byte[12];
        random.nextBytes(nonce);
        try {
            return new ProtectedKeys(cipher(Cipher.ENCRYPT_MODE, memberId, activeKeyId, nonce).doFinal(clear),
                    nonce, activeKeyId);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Member key encryption failed");
        } finally {
            Arrays.fill(clear, (byte) 0);
            Arrays.fill(app, (byte) 0);
            Arrays.fill(secret, (byte) 0);
        }
    }

    @Override
    public Keys open(long memberId, ProtectedKeys keys) {
        byte[] clear = null;
        try {
            clear = cipher(Cipher.DECRYPT_MODE, memberId, keys.keyId(), keys.nonce()).doFinal(keys.ciphertext());
            ByteBuffer buffer = ByteBuffer.wrap(clear);
            int length = buffer.getInt();
            if (length <= 0 || length >= buffer.remaining()) {
                throw new IllegalStateException();
            }
            return new Keys(new String(clear, Integer.BYTES, length, StandardCharsets.UTF_8),
                    new String(clear, Integer.BYTES + length, buffer.remaining() - length, StandardCharsets.UTF_8));
        } catch (GeneralSecurityException | RuntimeException exception) {
            throw new IllegalStateException("Member key decryption failed");
        } finally {
            if (clear != null) {
                Arrays.fill(clear, (byte) 0);
            }
        }
    }

    private Cipher cipher(int mode, long memberId, String keyId, byte[] nonce) throws GeneralSecurityException {
        var cipher = Cipher.getInstance("AES/GCM/NoPadding");
        String setting = activeKeyId.equals(keyId)
                ? "TRADE101_MEMBER_ENCRYPTION_KEY" : "TRADE101_MEMBER_PREVIOUS_ENCRYPTION_KEYS";
        cipher.init(mode, key(encryptionKeys.get(keyId), "AES", setting), new GCMParameterSpec(128, nonce));
        cipher.updateAAD(("trade101:member:kiwoom:" + memberId).getBytes(StandardCharsets.UTF_8));
        return cipher;
    }

    private SecretKeySpec key(String encoded, String algorithm, String setting) {
        try {
            byte[] bytes = Base64.getDecoder().decode(encoded);
            if (bytes.length == 32) {
                return new SecretKeySpec(bytes, algorithm);
            }
        } catch (IllegalArgumentException | NullPointerException ignored) {
        }
        log.error("회원 자격증명 보호 설정 오류 setting={} reason=EXPECTED_BASE64_32_BYTES configured={}",
                setting, encoded != null && !encoded.isBlank());
        throw new IllegalStateException("Member credential key is missing or invalid");
    }
}
