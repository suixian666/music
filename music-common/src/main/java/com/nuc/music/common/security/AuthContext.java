package com.nuc.music.common.security;

/**
 * 当前请求的登录用户上下文，由拦截器在请求结束时清理。
 */
public final class AuthContext {

    private static final ThreadLocal<AuthUser> HOLDER = new ThreadLocal<>();

    private AuthContext() {
    }

    /** 写入当前登录用户。 */
    public static void set(AuthUser user) {
        HOLDER.set(user);
    }

    /** 取当前登录用户，未登录返回 null。 */
    public static AuthUser get() {
        return HOLDER.get();
    }

    /** 取当前登录用户 ID，未登录返回 null。 */
    public static Long userId() {
        AuthUser user = HOLDER.get();
        return user == null ? null : user.userId();
    }

    /** 清理，避免线程复用时串号。 */
    public static void clear() {
        HOLDER.remove();
    }
}
