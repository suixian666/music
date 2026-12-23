package com.nuc.music.config;

import com.nuc.music.common.util.StringUtils;
import com.nuc.music.config.properties.AppProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.HandlerTypePredicate;
import org.springframework.web.servlet.config.annotation.PathMatchConfigurer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Web MVC 配置。
 *
 * <p>将配置项 {@code app.api.prefix} 作为全局前缀自动挂载到所有 {@link RestController} 上，
 * 控制层无需逐个声明前缀。</p>
 *
 * @author aigw
 * @since 1.0.0
 */
@Configuration
public class WebMvcConfig implements WebMvcConfigurer {

    private final AppProperties appProperties;

    /**
     * 构造 Web MVC 配置。
     *
     * @param appProperties 应用配置
     */
    public WebMvcConfig(AppProperties appProperties) {
        this.appProperties = appProperties;
    }

    @Override
    public void configurePathMatch(PathMatchConfigurer configurer) {
        String prefix = appProperties.getApi().getPrefix();
        if (StringUtils.isNotBlank(prefix) && !"/".equals(prefix)) {
            configurer.addPathPrefix(prefix, HandlerTypePredicate.forAnnotation(RestController.class));
        }
    }
}
