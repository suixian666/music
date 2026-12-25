package com.nuc.music.common.security;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 从 JWT 解析出的当前登录用户。
 *
 * @param userId   用户 ID
 * @param username 登录名
 * @param roles    角色编码列表
 */
public record AuthUser(Long userId, String username, List<String> roles) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 是否为系统管理员。 */
    public boolean isAdmin() {
        return roles != null && roles.contains("ADMIN");
    }
}
