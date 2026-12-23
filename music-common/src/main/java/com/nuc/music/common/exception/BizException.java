package com.nuc.music.common.exception;

import lombok.Getter;

import java.io.Serial;

/**
 * 业务异常。
 *
 * <p>业务代码只需抛出该异常，由全局异常处理器统一转换为标准响应，
 * 禁止在业务代码中直接向调用方抛出受检异常或裸运行时异常。</p>
 *
 * @author aigw
 * @since 1.0.0
 */
@Getter
public class BizException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 错误码。 */
    private final ErrorCode errorCode;

    /** 对应 HTTP 状态码。 */
    private final int httpStatus;

    /**
     * 使用错误码默认消息构造异常。
     *
     * @param errorCode 错误码
     */
    public BizException(ErrorCode errorCode) {
        super(errorCode.getMessage());
        this.errorCode = errorCode;
        this.httpStatus = errorCode.getHttpStatus();
    }

    /**
     * 使用自定义消息构造异常。
     *
     * @param errorCode 错误码
     * @param message   自定义消息
     */
    public BizException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
        this.httpStatus = errorCode.getHttpStatus();
    }

    /**
     * 使用错误码与原始异常构造异常。
     *
     * @param errorCode 错误码
     * @param cause     原始异常
     */
    public BizException(ErrorCode errorCode, Throwable cause) {
        super(errorCode.getMessage(), cause);
        this.errorCode = errorCode;
        this.httpStatus = errorCode.getHttpStatus();
    }

    /**
     * 使用自定义消息与原始异常构造异常。
     *
     * @param errorCode 错误码
     * @param message   自定义消息
     * @param cause     原始异常
     */
    public BizException(ErrorCode errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
        this.httpStatus = errorCode.getHttpStatus();
    }
}
