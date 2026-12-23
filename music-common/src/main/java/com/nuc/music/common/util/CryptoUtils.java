package com.nuc.music.common.util;

import lombok.extern.slf4j.Slf4j;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/**
 * 加解密与摘要工具类。
 *
 * <p>所有方法均为静态无状态实现，可直接全局调用。
 * 对称加密使用 AES/GCM（随机 IV，认证加密）；非对称使用 RSA 2048。
 * 生产环境密钥必须由密钥管理服务提供，禁止硬编码。</p>
 *
 * @author aigw
 * @since 1.0.0
 */
@Slf4j
public final class CryptoUtils {

    private static final String AES = "AES";
    private static final String AES_TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int GCM_IV_LENGTH = 12;
    private static final int GCM_TAG_LENGTH = 128;

    private static final String RSA = "RSA";
    private static final int RSA_KEY_SIZE = 2048;
    private static final String RSA_TRANSFORMATION = "RSA/ECB/OAEPWithSHA-256AndMGF1Padding";
    private static final String RSA_SIGN_ALGORITHM = "SHA256withRSA";

    private static final String HMAC_SHA256 = "HmacSHA256";
    private static final char[] HEX = "0123456789abcdef".toCharArray();
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private CryptoUtils() {
    }

    /**
     * 计算 MD5 摘要（小写十六进制）。
     *
     * @param text 原文
     * @return 摘要
     */
    public static String md5(String text) {
        return digest("MD5", text);
    }

    /**
     * 计算 SHA-256 摘要（小写十六进制）。
     *
     * @param text 原文
     * @return 摘要
     */
    public static String sha256(String text) {
        return digest("SHA-256", text);
    }

    /**
     * 计算 HMAC-SHA256（小写十六进制）。
     *
     * @param text 原文
     * @param key  密钥
     * @return 摘要
     */
    public static String hmacSha256(String text, String key) {
        try {
            Mac mac = Mac.getInstance(HMAC_SHA256);
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), HMAC_SHA256));
            return toHex(mac.doFinal(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException("HMAC-SHA256 计算失败", ex);
        }
    }

    /**
     * AES/GCM 加密。
     *
     * @param plainText 明文
     * @param key       密钥，长度必须为 16/24/32 字节
     * @return Base64(IV + 密文)
     */
    public static String aesEncrypt(String plainText, String key) {
        try {
            byte[] iv = new byte[GCM_IV_LENGTH];
            SECURE_RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(AES_TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, aesKey(key), new GCMParameterSpec(GCM_TAG_LENGTH, iv));
            byte[] cipherText = cipher.doFinal(plainText.getBytes(StandardCharsets.UTF_8));
            byte[] result = new byte[iv.length + cipherText.length];
            System.arraycopy(iv, 0, result, 0, iv.length);
            System.arraycopy(cipherText, 0, result, iv.length, cipherText.length);
            return Base64.getEncoder().encodeToString(result);
        } catch (Exception ex) {
            throw new IllegalStateException("AES 加密失败", ex);
        }
    }

    /**
     * AES/GCM 解密。
     *
     * @param cipherTextBase64 Base64(IV + 密文)
     * @param key              密钥，长度必须为 16/24/32 字节
     * @return 明文
     */
    public static String aesDecrypt(String cipherTextBase64, String key) {
        try {
            byte[] raw = Base64.getDecoder().decode(cipherTextBase64);
            if (raw.length <= GCM_IV_LENGTH) {
                throw new IllegalArgumentException("密文长度不足");
            }
            byte[] iv = new byte[GCM_IV_LENGTH];
            System.arraycopy(raw, 0, iv, 0, GCM_IV_LENGTH);
            byte[] cipherText = new byte[raw.length - GCM_IV_LENGTH];
            System.arraycopy(raw, GCM_IV_LENGTH, cipherText, 0, cipherText.length);
            Cipher cipher = Cipher.getInstance(AES_TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, aesKey(key), new GCMParameterSpec(GCM_TAG_LENGTH, iv));
            return new String(cipher.doFinal(cipherText), StandardCharsets.UTF_8);
        } catch (Exception ex) {
            throw new IllegalStateException("AES 解密失败", ex);
        }
    }

    /**
     * 生成 RSA 密钥对。
     *
     * @return RSA 密钥对
     */
    public static KeyPair generateRsaKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance(RSA);
            generator.initialize(RSA_KEY_SIZE, SECURE_RANDOM);
            return generator.generateKeyPair();
        } catch (Exception ex) {
            throw new IllegalStateException("RSA 密钥对生成失败", ex);
        }
    }

    /**
     * RSA 公钥加密。
     *
     * @param plainText    明文
     * @param publicKeyB64 Base64 编码的 X.509 公钥
     * @return Base64 密文
     */
    public static String rsaEncrypt(String plainText, String publicKeyB64) {
        try {
            PublicKey publicKey = KeyFactory.getInstance(RSA)
                    .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(publicKeyB64)));
            Cipher cipher = Cipher.getInstance(RSA_TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, publicKey);
            return Base64.getEncoder().encodeToString(cipher.doFinal(plainText.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException("RSA 加密失败", ex);
        }
    }

    /**
     * RSA 私钥解密。
     *
     * @param cipherTextB64 Base64 密文
     * @param privateKeyB64 Base64 编码的 PKCS#8 私钥
     * @return 明文
     */
    public static String rsaDecrypt(String cipherTextB64, String privateKeyB64) {
        try {
            PrivateKey privateKey = KeyFactory.getInstance(RSA)
                    .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(privateKeyB64)));
            Cipher cipher = Cipher.getInstance(RSA_TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, privateKey);
            return new String(cipher.doFinal(Base64.getDecoder().decode(cipherTextB64)), StandardCharsets.UTF_8);
        } catch (Exception ex) {
            throw new IllegalStateException("RSA 解密失败", ex);
        }
    }

    /**
     * RSA 签名。
     *
     * @param content       待签名内容
     * @param privateKeyB64 Base64 编码的 PKCS#8 私钥
     * @return Base64 签名值
     */
    public static String rsaSign(String content, String privateKeyB64) {
        try {
            PrivateKey privateKey = KeyFactory.getInstance(RSA)
                    .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(privateKeyB64)));
            Signature signature = Signature.getInstance(RSA_SIGN_ALGORITHM);
            signature.initSign(privateKey);
            signature.update(content.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(signature.sign());
        } catch (Exception ex) {
            throw new IllegalStateException("RSA 签名失败", ex);
        }
    }

    /**
     * RSA 验签。
     *
     * @param content      原内容
     * @param signB64      Base64 签名值
     * @param publicKeyB64 Base64 编码的 X.509 公钥
     * @return true 表示验签通过
     */
    public static boolean rsaVerify(String content, String signB64, String publicKeyB64) {
        try {
            PublicKey publicKey = KeyFactory.getInstance(RSA)
                    .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(publicKeyB64)));
            Signature signature = Signature.getInstance(RSA_SIGN_ALGORITHM);
            signature.initVerify(publicKey);
            signature.update(content.getBytes(StandardCharsets.UTF_8));
            return signature.verify(Base64.getDecoder().decode(signB64));
        } catch (Exception ex) {
            throw new IllegalStateException("RSA 验签失败", ex);
        }
    }

    /**
     * 生成随机 AES 密钥（Base64）。
     *
     * @return Base64 密钥
     */
    public static String generateAesKey() {
        try {
            KeyGenerator keyGenerator = KeyGenerator.getInstance(AES);
            keyGenerator.init(256, SECURE_RANDOM);
            SecretKey secretKey = keyGenerator.generateKey();
            return Base64.getEncoder().encodeToString(secretKey.getEncoded());
        } catch (Exception ex) {
            throw new IllegalStateException("AES 密钥生成失败", ex);
        }
    }

    private static SecretKeySpec aesKey(String key) {
        byte[] keyBytes = key.getBytes(StandardCharsets.UTF_8);
        if (keyBytes.length != 16 && keyBytes.length != 24 && keyBytes.length != 32) {
            throw new IllegalArgumentException("AES 密钥长度必须为 16/24/32 字节");
        }
        return new SecretKeySpec(keyBytes, AES);
    }

    private static String digest(String algorithm, String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance(algorithm);
            return toHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException(algorithm + " 摘要计算失败", ex);
        }
    }

    private static String toHex(byte[] bytes) {
        char[] chars = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int b = bytes[i] & 0xFF;
            chars[i * 2] = HEX[b >>> 4];
            chars[i * 2 + 1] = HEX[b & 0x0F];
        }
        return new String(chars);
    }
}
