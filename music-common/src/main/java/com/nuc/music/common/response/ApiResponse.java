package com.nuc.music.common.response;

import com.nuc.music.common.exception.ErrorCode;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Getter;
import lombok.ToString;

import java.io.Serial;
import java.io.Serializable;

/**
 * 全局统一响应结构。
 *
 * <p>所有对外接口的正常返回与异常返回均使用该结构，包含四个核心字段：
 * 状态码（code）、返回消息（message）、业务数据（data）、请求时间戳（timestamp）。</p>
 *
 * <p>约定：{@code code == 0} 表示成功，其余为业务错误码，具体含义见 {@link ErrorCode}。</p>
 *
 * @param <T> 业务数据类型
 * @author aigw
 * @since 1.0.0
 */
@Getter
@ToString
public class ApiResponse<T> implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 状态码，0 表示成功。 */
    private final int code;

    /** 返回消息。 */
    private final String message;

    /** 业务数据。 */
    private final T data;

    /** 请求时间戳（毫秒）。 */
    private final long timestamp;

    private ApiResponse(int code, String message, T data) {
        this.code = code;
        this.message = message;
        this.data = data;
        this.timestamp = System.currentTimeMillis();
    }

    /**
     * 构造成功响应。
     *
     * @param data 业务数据
     * @param <T>  业务数据类型
     * @return 成功响应
     */
    public static <T> ApiResponse<T> success(T data) {
        return new ApiResponse<>(ErrorCode.SUCCESS.getCode(), ErrorCode.SUCCESS.getMessage(), data);
    }

    /**
     * 构造无数据的成功响应。
     *
     * @param <T> 业务数据类型
     * @return 成功响应
     */
    public static <T> ApiResponse<T> success() {
        return success(null);
    }

    /**
     * 构造错误响应。
     *
     * @param errorCode 错误码枚举
     * @param <T>       业务数据类型
     * @return 错误响应
     */
    public static <T> ApiResponse<T> failure(ErrorCode errorCode) {
        return new ApiResponse<>(errorCode.getCode(), errorCode.getMessage(), null);
    }

    /**
     * 构造自定义消息的错误响应。
     *
     * @param errorCode 错误码枚举
     * @param message   自定义错误消息
     * @param <T>       业务数据类型
     * @return 错误响应
     */
    public static <T> ApiResponse<T> failure(ErrorCode errorCode, String message) {
        return new ApiResponse<>(errorCode.getCode(), message, null);
    }

    /**
     * 构造指定状态码与消息的错误响应。
     *
     * @param code    状态码
     * @param message 错误消息
     * @param <T>     业务数据类型
     * @return 错误响应
     */
    public static <T> ApiResponse<T> failure(int code, String message) {
        return new ApiResponse<>(code, message, null);
    }

    /**
     * 判断响应是否成功。
     *
     * @return true 表示成功
     */
    @JsonIgnore
    public boolean isSuccess() {
        return this.code == ErrorCode.SUCCESS.getCode();
    }
}
