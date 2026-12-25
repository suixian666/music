package com.nuc.music.common.security;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 标记仅系统管理员（ADMIN 角色）可访问的接口。
 *
 * <p>由 {@code JwtAuthInterceptor} 在进入 Controller 前校验：未登录返回 401，
 * 已登录但无 ADMIN 角色返回 403。</p>
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface AdminOnly {
}
