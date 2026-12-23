package com.nuc.music.common.enums;

import lombok.Getter;

/**
 * 运行环境类型。
 *
 * @author aigw
 * @since 1.0.0
 */
@Getter
public enum EnvType {

    /** 开发环境。 */
    DEV("dev", "开发环境"),

    /** 测试环境。 */
    TEST("test", "测试环境"),

    /** 生产环境。 */
    PROD("prod", "生产环境");

    /** 环境编码，与 Spring Profile 一致。 */
    private final String code;

    /** 环境描述。 */
    private final String description;

    EnvType(String code, String description) {
        this.code = code;
        this.description = description;
    }

    /**
     * 根据编码解析环境类型。
     *
     * @param code 环境编码
     * @return 环境类型
     * @throws IllegalArgumentException 编码不受支持时抛出
     */
    public static EnvType of(String code) {
        for (EnvType type : values()) {
            if (type.code.equalsIgnoreCase(code)) {
                return type;
            }
        }
        throw new IllegalArgumentException("不支持的环境编码：" + code);
    }
}
