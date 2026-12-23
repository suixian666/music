package com.nuc.music.common.constant;

import java.time.ZoneId;

/**
 * 通用常量。
 *
 * @author aigw
 * @since 1.0.0
 */
public final class CommonConstants {

    /** 链路标识请求/响应头。 */
    public static final String TRACE_ID_HEADER = "X-Trace-Id";

    /** 默认接口统一前缀。 */
    public static final String DEFAULT_API_PREFIX = "/api";

    /** 开发环境标识。 */
    public static final String ENV_DEV = "dev";

    /** 测试环境标识。 */
    public static final String ENV_TEST = "test";

    /** 生产环境标识。 */
    public static final String ENV_PROD = "prod";

    /** 日期时间格式。 */
    public static final String DATE_TIME_PATTERN = "yyyy-MM-dd HH:mm:ss";

    /** 日期格式。 */
    public static final String DATE_PATTERN = "yyyy-MM-dd";

    /** 小时键格式。 */
    public static final String HOUR_KEY_PATTERN = "yyyyMMddHH";

    /** 日键格式。 */
    public static final String DAY_KEY_PATTERN = "yyyyMMdd";

    /** 月键格式。 */
    public static final String MONTH_KEY_PATTERN = "yyyyMM";

    /** 统一时区。 */
    public static final ZoneId ZONE_ID = ZoneId.of("Asia/Shanghai");

    private CommonConstants() {
    }
}
