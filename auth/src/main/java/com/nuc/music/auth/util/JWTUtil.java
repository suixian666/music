package com.nuc.music.auth.util;

import cn.hutool.jwt.JWT;
import cn.hutool.jwt.JWTException;
import cn.hutool.jwt.JWTValidator;
import cn.hutool.jwt.RegisteredPayload;
import cn.hutool.jwt.signers.JWTSigner;
import cn.hutool.jwt.signers.JWTSignerUtil;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.List;

/**
 * JWT 生成与校验工具，签名算法固定为 HS256。
 */
@Component
public class JWTUtil {

    /** 登录用户名的自定义 Claim 名称。 */
    public static final String CLAIM_USERNAME = "username";

    /** 角色编码列表的 Claim 名称。 */
    public static final String CLAIM_ROLES = "roles";

    private static final int MIN_SECRET_BYTES = 32;

    private final String issuer;
    private final long expireSeconds;
    private final JWTSigner signer;

    public JWTUtil(@Value("${auth.jwt.secret}") String secret,
                   @Value("${auth.jwt.issuer:music-auth}") String issuer,
                   @Value("${auth.jwt.expire-seconds:604800}") long expireSeconds) {
        byte[] key = secret == null ? new byte[0] : secret.getBytes(StandardCharsets.UTF_8);
        if (key.length < MIN_SECRET_BYTES) {
            throw new IllegalArgumentException("auth.jwt.secret 的 UTF-8 长度不能少于 32 字节");
        }
        if (issuer == null || issuer.isBlank()) {
            throw new IllegalArgumentException("auth.jwt.issuer 不能为空");
        }
        if (expireSeconds <= 0) {
            throw new IllegalArgumentException("auth.jwt.expire-seconds 必须大于 0");
        }

        this.issuer = issuer;
        this.expireSeconds = expireSeconds;
        this.signer = JWTSignerUtil.hs256(key);
    }

    /**
     * 生成 JWT：sub 保存用户 ID，username Claim 保存登录名。
     */
    public String createToken(Long userId, String username) {
        return createToken(userId, username, List.of());
    }

    /**
     * 生成 JWT：sub 保存用户 ID，username 保存登录名，roles 保存角色编码。
     */
    public String createToken(Long userId, String username, List<String> roles) {
        if (userId == null || username == null || username.isBlank()) {
            throw new IllegalArgumentException("用户 ID 和用户名不能为空");
        }

        Date now = new Date();
        Date expiresAt = new Date(now.getTime() + expireSeconds * 1000L);
        return JWT.create()
                .setIssuer(issuer)
                .setSubject(String.valueOf(userId))
                .setIssuedAt(now)
                .setExpiresAt(expiresAt)
                .setPayload(CLAIM_USERNAME, username)
                .setPayload(CLAIM_ROLES, roles == null ? List.of() : roles)
                .sign(signer);
    }

    /**
     * 校验 JWT 的算法、签名、颁发者和有效期，并返回解析结果。
     *
     * @throws JWTException token 非法、被篡改或已过期
     */
    public JWT parseToken(String token) {
        if (token == null || token.isBlank()) {
            throw new JWTException("JWT 不能为空");
        }

        try {
            JWT jwt = JWT.of(token);
            JWTValidator.of(jwt).validateAlgorithm(signer);
            if (!jwt.setSigner(signer).verify()) {
                throw new JWTException("JWT 签名无效");
            }
            JWTValidator.of(jwt).validateDate();
            if (!issuer.equals(String.valueOf(jwt.getPayload(RegisteredPayload.ISSUER)))) {
                throw new JWTException("JWT 颁发者不匹配");
            }
            return jwt;
        } catch (JWTException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new JWTException("JWT 校验失败", ex);
        }
    }

    /**
     * 校验 token 是否有效，失败时返回 false。
     */
    public boolean verify(String token) {
        try {
            parseToken(token);
            return true;
        } catch (Exception ex) {
            return false;
        }
    }

    /**
     * 获取 token 中的用户 ID。
     */
    public Long getUserId(String token) {
        Object subject = parseToken(token).getPayload(RegisteredPayload.SUBJECT);
        return Long.valueOf(String.valueOf(subject));
    }

    /**
     * 获取 token 中的登录名。
     */
    public String getUsername(String token) {
        Object username = parseToken(token).getPayload(CLAIM_USERNAME);
        return username == null ? null : String.valueOf(username);
    }
}
