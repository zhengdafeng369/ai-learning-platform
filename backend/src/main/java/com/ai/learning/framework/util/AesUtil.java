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

/**
 * 敏感字段加解密工具（目前用于身份证号），同时提供可做等值检索的确定性索引。
 * <p>
 * 加密算法为 AES-256-GCM，每次加密使用随机 nonce，因此同一明文两次密文不同，无法直接按密文等值查询；
 * 需要唯一约束或精确查询时使用 {@link #lookupPrefix(String)} 生成的 HMAC 索引前缀，
 * 该前缀同时作为 GCM 的附加认证数据（AAD），把密文与它自己的索引绑定，避免密文被调到别的记录上仍能解开。
 * <p>
 * 密文格式为 {@code v2:{64 位十六进制 HMAC}:{Base64(nonce+密文)}}；不带 {@code v2:} 前缀的是历史 AES/ECB 数据，
 * 仍可解密，新写入一律使用 v2。
 * <p>
 * 约束：密钥由 {@code aes.secret-key} 注入，长度不足 32 字节或沿用示例默认值时启动直接失败；
 * 密钥轮换必须先做数据重加密，否则历史密文不可解。静态方法依赖 Spring 完成初始化，
 * 单测中需要自行构造实例。
 */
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

    /**
     * 加密明文，返回带版本前缀与检索索引的完整密文。
     *
     * @param value 明文，null 时原样返回 null
     * @return 可入库的密文字符串
     */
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

    /**
     * 解密 {@link #encrypt} 产出的密文，兼容历史 ECB 数据。
     *
     * @param value 密文，null 时原样返回 null
     * @return 明文
     * @throws IllegalStateException 格式错误、密钥不匹配或被篡改（GCM 校验失败）时抛出
     */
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

    /**
     * 计算确定性检索前缀：同一明文恒得同一结果，可用于唯一索引与等值查询，且不可逆。
     *
     * @param value 明文
     * @return 形如 {@code v2:{64 位十六进制}:} 的前缀
     */
    public static String lookupPrefix(String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(keys.lookup());
            return VERSION + HexFormat.of().formatHex(mac.doFinal(value.getBytes(StandardCharsets.UTF_8))) + ":";
        } catch (GeneralSecurityException error) {
            throw new IllegalStateException("身份证索引计算失败", error);
        }
    }

    /**
     * 计算历史（ECB 时期）数据的检索值，仅用于兼容存量记录的查询与迁移。
     *
     * @param value 明文
     * @return 历史算法下的 Base64 检索值
     */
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
