package com.nuc.music.config.security;

import cn.hutool.jwt.JWT;
import cn.hutool.jwt.JWTValidator;
import cn.hutool.jwt.RegisteredPayload;
import cn.hutool.jwt.signers.JWTSigner;
import cn.hutool.jwt.signers.JWTSignerUtil;
import com.nuc.music.common.security.AuthUser;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * 校验 auth 服务签发的 JWT，并解析出登录用户。
 *
 * <p>与 auth 模块使用同一 HS256 密钥，密钥通过 {@code music.jwt.secret} 配置。</p>
 */
@Component
public class JwtTokenService {

    /** 角色列表的 Claim 名称。 */
    public static final String CLAIM_ROLES = "roles";

    /** 登录名的 Claim 名称。 */
    public static final String CLAIM_USERNAME = "username";

    private final JWTSigner signer;

    public JwtTokenService(@Value("${music.jwt.secret:music-auth-jwt-dev-secret-change-me-2026}") String secret) {
        byte[] key = secret == null ? new byte[0] : secret.getBytes(StandardCharsets.UTF_8);
        if (key.length < 32) {
            throw new IllegalArgumentException("music.jwt.secret 的 UTF-8 长度不能少于 32 字节");
        }
        this.signer = JWTSignerUtil.hs256(key);
    }

    /**
     * 校验签名与有效期，成功返回登录用户，失败返回 null。
     */
    public AuthUser verify(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        try {
            JWT jwt = JWT.of(token).setSigner(signer);
            if (!jwt.verify()) {
                return null;
            }
            JWTValidator.of(jwt).validateDate();

            String subject = String.valueOf(jwt.getPayload(RegisteredPayload.SUBJECT));
            if (subject.isBlank() || "null".equals(subject)) {
                return null;
            }
            Object username = jwt.getPayload(CLAIM_USERNAME);
            return new AuthUser(Long.valueOf(subject), username == null ? "" : String.valueOf(username), readRoles(jwt));
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private List<String> readRoles(JWT jwt) {
        Object payload = jwt.getPayload(CLAIM_ROLES);
        if (payload instanceof Collection<?> collection) {
            List<String> roles = new ArrayList<>(collection.size());
            for (Object item : collection) {
                if (item != null) {
                    roles.add(String.valueOf(item));
                }
            }
            return roles;
        }
        if (payload instanceof String text && !text.isBlank()) {
            return List.of(text.split(","));
        }
        return List.of();
    }
}
