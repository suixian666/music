package com.nuc.music.config.properties;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 应用基础配置。
 *
 * @author aigw
 * @since 1.0.0
 */
@Data
@Validated
@ConfigurationProperties(prefix = "app")
public class AppProperties {

    /** 应用名称。 */
    @NotBlank(message = "app.name 不能为空")
    private String name = "aigw-platform";

    /** 应用版本。 */
    @NotBlank(message = "app.version 不能为空")
    private String version = "1.0.0";

    /** 当前环境，必须与激活的 Profile 一致。 */
    @NotBlank(message = "app.env 不能为空")
    @Pattern(regexp = "^(dev|test|prod)$", message = "app.env 仅允许 dev/test/prod")
    private String env = "dev";

    /** 是否启用演示接口（生产必须关闭）。 */
    private boolean demoEnabled = false;

    /** 接口前缀配置。 */
    @Valid
    @NotNull(message = "app.api 不能为空")
    private Api api = new Api();

    /**
     * 接口前缀配置。
     */
    @Data
    public static class Api {

        /** 统一路由前缀，必须以 / 开头。 */
        @NotBlank(message = "app.api.prefix 不能为空")
        @Pattern(regexp = "^/[A-Za-z0-9_\\-/]*$", message = "app.api.prefix 必须以 / 开头且仅允许字母、数字、下划线、横线与斜线")
        private String prefix = "/api";
    }
}
