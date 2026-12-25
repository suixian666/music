package com.nuc.music.config.security;

import com.nuc.music.common.exception.BizException;
import com.nuc.music.common.exception.ErrorCode;
import com.nuc.music.common.security.AdminOnly;
import com.nuc.music.common.security.AuthContext;
import com.nuc.music.common.security.AuthUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 解析请求头里的 JWT 并写入 {@link AuthContext}；
 * 遇到标注 {@link AdminOnly} 的接口时校验 ADMIN 角色。
 */
public class JwtAuthInterceptor implements HandlerInterceptor {

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtTokenService tokenService;

    public JwtAuthInterceptor(JwtTokenService tokenService) {
        this.tokenService = tokenService;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (HttpMethod.OPTIONS.matches(request.getMethod()) || !(handler instanceof HandlerMethod handlerMethod)) {
            return true;
        }

        AuthUser user = tokenService.verify(resolveToken(request));
        if (user != null) {
            AuthContext.set(user);
        }

        AdminOnly adminOnly = handlerMethod.getMethodAnnotation(AdminOnly.class);
        if (adminOnly == null) {
            adminOnly = handlerMethod.getBeanType().getAnnotation(AdminOnly.class);
        }
        if (adminOnly == null) {
            return true;
        }

        if (user == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "请先登录");
        }
        if (!user.isAdmin()) {
            throw new BizException(ErrorCode.FORBIDDEN, "需要系统管理员权限");
        }
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        AuthContext.clear();
    }

    private String resolveToken(HttpServletRequest request) {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header == null || header.isBlank()) {
            return null;
        }
        return header.startsWith(BEARER_PREFIX) ? header.substring(BEARER_PREFIX.length()).trim() : header.trim();
    }
}
