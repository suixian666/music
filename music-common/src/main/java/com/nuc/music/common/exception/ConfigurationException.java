package com.nuc.music.common.exception;

import lombok.Getter;

import java.io.Serial;

/**
 * 配置异常。
 *
 * <p>用于服务启动阶段校验配置合法性，一旦抛出即终止启动，
 * 避免带病运行导致后续不可预期的生产问题。</p>
 *
 * @author aigw
 * @since 1.0.0
 */
@Getter
public class ConfigurationException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 出错的配置项。 */
    private final String configKey;

    /**
     * 构造配置异常。
     *
     * @param configKey 配置项
     * @param message   错误说明
     */
    public ConfigurationException(String configKey, String message) {
        super("配置项 [" + configKey + "] 非法：" + message);
        this.configKey = configKey;
    }
}
