package com.nuc.music.config.security;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 注册 JWT 拦截器。未标注 {@link com.nuc.music.common.security.AdminOnly}
 * 的接口不做拦截，仅解析身份。
 */
@Configuration
public class SecurityWebConfig implements WebMvcConfigurer {

    private final JwtAuthInterceptor interceptor;

    public SecurityWebConfig(JwtTokenService tokenService) {
        this.interceptor = new JwtAuthInterceptor(tokenService);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(interceptor).addPathPatterns("/**");
    }
}
