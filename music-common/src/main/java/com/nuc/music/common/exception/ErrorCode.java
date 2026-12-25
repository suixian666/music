package com.nuc.music.common.exception;

import lombok.Getter;

/**
 * 全局错误码枚举。
 *
 * <p>约定：0 表示成功；4xxxx 表示客户端错误；5xxxx 表示服务端错误。
 * 错误码一经发布不得修改含义，新增错误码需同步更新前端与接口文档。</p>
 *
 * @author aigw
 * @since 1.0.0
 */
@Getter
public enum ErrorCode {

    /** 成功。 */
    SUCCESS(200, "success", 200),

    /** 参数校验失败。 */
    PARAM_INVALID(40001, "参数校验失败", 400),

    /** 请求体不可解析。 */
    REQUEST_BODY_INVALID(40002, "请求体格式错误", 400),

    /** 缺少请求参数。 */
    PARAM_MISSING(40003, "缺少必要请求参数", 400),

    /** 参数类型不匹配。 */
    PARAM_TYPE_MISMATCH(40004, "参数类型不匹配", 400),

    /** 未认证。 */
    UNAUTHORIZED(40101, "未认证或凭证已失效", 401),

    /** 无权限。 */
    FORBIDDEN(40301, "无访问权限", 403),

    /** 资源不存在。 */
    NOT_FOUND(40401, "请求的资源不存在", 404),

    /** 请求方法不支持。 */
    METHOD_NOT_ALLOWED(40501, "请求方法不支持", 405),

    /** 资源冲突。 */
    CONFLICT(40901, "资源状态冲突", 409),

    /** 请求过于频繁。 */
    RATE_LIMITED(42901, "请求过于频繁，请稍后重试", 429),

    /** 系统内部错误。 */
    SYSTEM_ERROR(50000, "系统内部错误", 500),

    /** 配置错误。 */
    CONFIG_ERROR(50001, "配置校验失败", 500),

    /** 数据库不可用。 */
    DB_UNAVAILABLE(50301, "数据库不可用", 503),

    /** 服务已降级。 */
    SERVICE_DEGRADED(50302, "服务已降级", 503),

    /** 功能未实现。 */
    NOT_IMPLEMENTED(50101, "功能尚未实现", 501);

    /** 业务状态码。 */
    private final int code;

    /** 默认消息。 */
    private final String message;

    /** 对应 HTTP 状态码。 */
    private final int httpStatus;

    ErrorCode(int code, String message, int httpStatus) {
        this.code = code;
        this.message = message;
        this.httpStatus = httpStatus;
    }
}
