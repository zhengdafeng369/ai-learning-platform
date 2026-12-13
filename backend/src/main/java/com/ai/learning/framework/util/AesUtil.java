package com.ai.learning.framework.util;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;

@Component
public class AesUtil {
    private static final String VERSION = "v2:";
    private static final String LEGACY_SECRET = "defaultSecretKey1234567890!@#";
    private static final SecureRandom RANDOM = new SecureRandom();

    private record Keys(SecretKeySpec encryption, SecretKeySpec lookup) {}
    // MyBatis instantiates field type handlers outside Spring.
    private static volatile Keys keys;

    public AesUtil(@Value("${aes.secret-key}") String secret) throws GeneralSecurityException {
        byte[] configured = secret.getBytes(StandardCharsets.UTF_8);
        if (configured.length < 32 || secret.isBlank() || LEGACY_SECRET.equals(secret)) {
            throw new IllegalStateException("必须配置至少 32 字节的 AES_SECRET_KEY");
        }
        keys = new Keys(new SecretKeySpec(derive(configured, "id-card/encryption"), "AES"),
                new SecretKeySpec(derive(configured, "id-card/lookup"), "HmacSHA256"));
    }

    public static String encrypt(String value) {
        if (value == null) return null;
        try {
            String prefix = lookupPrefix(value);
            byte[] nonce = new byte[12];
            RANDOM.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, keys.encryption(), new GCMParameterSpec(128, nonce));
            cipher.updateAAD(prefix.getBytes(StandardCharsets.US_ASCII));
            byte[] encrypted = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
            byte[] payload = Arrays.copyOf(nonce, nonce.length + encrypted.length);
            System.arraycopy(encrypted, 0, payload, nonce.length, encrypted.length);
            return prefix + Base64.getUrlEncoder().withoutPadding().encodeToString(payload);
        } catch (GeneralSecurityException error) {
            throw new IllegalStateException("身份证加密失败", error);
        }
    }

    public static String decrypt(String value) {
        if (value == null) return null;
        try {
            if (!value.startsWith(VERSION)) {
                return new String(legacyCipher(Cipher.DECRYPT_MODE).doFinal(Base64.getDecoder().decode(value)),
                        StandardCharsets.UTF_8);
            }
            int payloadStart = value.indexOf(':', VERSION.length()) + 1;
            if (payloadStart != VERSION.length() + 65) throw new IllegalArgumentException("身份证密文格式错误");
            byte[] payload = Base64.getUrlDecoder().decode(value.substring(payloadStart));
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, keys.encryption(), new GCMParameterSpec(128, payload, 0, 12));
            cipher.updateAAD(value.substring(0, payloadStart).getBytes(StandardCharsets.US_ASCII));
            return new String(cipher.doFinal(payload, 12, payload.length - 12), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException error) {
            throw new IllegalStateException("身份证解密失败", error);
        }
    }

    public static String lookupPrefix(String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(keys.lookup());
            return VERSION + HexFormat.of().formatHex(mac.doFinal(value.getBytes(StandardCharsets.UTF_8))) + ":";
        } catch (GeneralSecurityException error) {
            throw new IllegalStateException("身份证索引计算失败", error);
        }
    }

    public static String legacyLookup(String value) {
        try {
            return Base64.getEncoder().encodeToString(
                    legacyCipher(Cipher.ENCRYPT_MODE).doFinal(value.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException error) {
            throw new IllegalStateException("历史身份证索引计算失败", error);
        }
    }

    private static Cipher legacyCipher(int mode) throws GeneralSecurityException {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(LEGACY_SECRET.getBytes(StandardCharsets.UTF_8));
        Cipher cipher = Cipher.getInstance("AES/ECB/PKCS5Padding");
        cipher.init(mode, new SecretKeySpec(digest, "AES"));
        return cipher;
    }

    private static byte[] derive(byte[] key, String purpose) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(purpose.getBytes(StandardCharsets.US_ASCII));
    }
}
