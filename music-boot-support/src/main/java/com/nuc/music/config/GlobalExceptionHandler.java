package com.nuc.music.config;

import com.nuc.music.common.context.TraceContext;
import com.nuc.music.common.exception.BizException;
import com.nuc.music.common.exception.ErrorCode;
import com.nuc.music.common.response.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.stream.Collectors;

/**
 * 全局异常处理器。
 *
 * <p>所有未被业务捕获的异常在此统一转换为标准响应，并记录完整异常栈；
 * 任何异常都不会导致服务进程退出。</p>
 *
 * @author aigw
 * @since 1.0.0
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    /**
     * 处理业务异常。
     *
     * @param ex      业务异常
     * @param request 请求
     * @return 标准错误响应
     */
    @ExceptionHandler(BizException.class)
    public ResponseEntity<ApiResponse<Void>> handleBizException(BizException ex, HttpServletRequest request) {
        log.warn("业务异常，traceId={}，uri={}，code={}，message={}",
                TraceContext.get(), request.getRequestURI(), ex.getErrorCode().getCode(), ex.getMessage());
        return build(ex.getErrorCode(), ex.getMessage(), ex.getHttpStatus());
    }

    /**
     * 处理请求体参数校验异常。
     *
     * @param ex      校验异常
     * @param request 请求
     * @return 标准错误响应
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
                                                                         HttpServletRequest request) {
        String message = ex.getBindingResult().getFieldErrors().stream()
                .map(this::formatFieldError)
                .collect(Collectors.joining("；"));
        log.warn("参数校验失败，traceId={}，uri={}，detail={}", TraceContext.get(), request.getRequestURI(), message);
        return build(ErrorCode.PARAM_INVALID, message, ErrorCode.PARAM_INVALID.getHttpStatus());
    }

    /**
     * 处理方法级参数校验异常。
     *
     * @param ex      校验异常
     * @param request 请求
     * @return 标准错误响应
     */
    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiResponse<Void>> handleConstraintViolation(ConstraintViolationException ex,
                                                                      HttpServletRequest request) {
        String message = ex.getConstraintViolations().stream()
                .map(this::formatViolation)
                .collect(Collectors.joining("；"));
        log.warn("参数校验失败，traceId={}，uri={}，detail={}", TraceContext.get(), request.getRequestURI(), message);
        return build(ErrorCode.PARAM_INVALID, message, ErrorCode.PARAM_INVALID.getHttpStatus());
    }

    /**
     * 处理请求体不可解析异常。
     *
     * @param ex      解析异常
     * @param request 请求
     * @return 标准错误响应
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotReadable(HttpMessageNotReadableException ex,
                                                               HttpServletRequest request) {
        log.warn("请求体解析失败，traceId={}，uri={}，message={}",
                TraceContext.get(), request.getRequestURI(), ex.getMessage());
        return build(ErrorCode.REQUEST_BODY_INVALID, ErrorCode.REQUEST_BODY_INVALID.getMessage(),
                ErrorCode.REQUEST_BODY_INVALID.getHttpStatus());
    }

    /**
     * 处理缺少请求参数异常。
     *
     * @param ex      缺少参数异常
     * @param request 请求
     * @return 标准错误响应
     */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ApiResponse<Void>> handleMissingParam(MissingServletRequestParameterException ex,
                                                                HttpServletRequest request) {
        String message = "缺少必要参数：" + ex.getParameterName();
        log.warn("缺少请求参数，traceId={}，uri={}，message={}",
                TraceContext.get(), request.getRequestURI(), message);
        return build(ErrorCode.PARAM_MISSING, message, ErrorCode.PARAM_MISSING.getHttpStatus());
    }

    /**
     * 处理参数类型不匹配异常。
     *
     * @param ex      类型不匹配异常
     * @param request 请求
     * @return 标准错误响应
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiResponse<Void>> handleTypeMismatch(MethodArgumentTypeMismatchException ex,
                                                                HttpServletRequest request) {
        String message = "参数类型不匹配：" + ex.getName();
        log.warn("参数类型不匹配，traceId={}，uri={}，message={}",
                TraceContext.get(), request.getRequestURI(), message);
        return build(ErrorCode.PARAM_TYPE_MISMATCH, message, ErrorCode.PARAM_TYPE_MISMATCH.getHttpStatus());
    }

    /**
     * 处理请求方法不支持异常。
     *
     * @param ex      方法不支持异常
     * @param request 请求
     * @return 标准错误响应
     */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> handleMethodNotSupported(HttpRequestMethodNotSupportedException ex,
                                                                      HttpServletRequest request) {
        log.warn("请求方法不支持，traceId={}，uri={}，method={}",
                TraceContext.get(), request.getRequestURI(), ex.getMethod());
        return build(ErrorCode.METHOD_NOT_ALLOWED, ErrorCode.METHOD_NOT_ALLOWED.getMessage(),
                ErrorCode.METHOD_NOT_ALLOWED.getHttpStatus());
    }

    /**
     * 处理请求路径不存在的异常。
     *
     * @param ex      未找到处理器异常
     * @param request 请求
     * @return 标准错误响应
     */
    @ExceptionHandler(NoHandlerFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNoHandler(NoHandlerFoundException ex,
                                                             HttpServletRequest request) {
        log.warn("请求路径不存在，traceId={}，uri={}", TraceContext.get(), request.getRequestURI());
        return build(ErrorCode.NOT_FOUND, ErrorCode.NOT_FOUND.getMessage(), ErrorCode.NOT_FOUND.getHttpStatus());
    }

    /**
     * 处理静态资源不存在的异常。
     *
     * @param ex      资源未找到异常
     * @param request 请求
     * @return 标准错误响应
     */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNoResource(NoResourceFoundException ex,
                                                              HttpServletRequest request) {
        log.warn("请求资源不存在，traceId={}，uri={}", TraceContext.get(), request.getRequestURI());
        return build(ErrorCode.NOT_FOUND, ErrorCode.NOT_FOUND.getMessage(), ErrorCode.NOT_FOUND.getHttpStatus());
    }

    /**
     * 处理并发写入导致的唯一键/数据约束冲突。
     *
     * <p>并发重复提交时数据库唯一索引会抛出该异常，这里统一转换为可读提示，
     * 不向前端暴露 SQL 细节。</p>
     *
     * @param ex      数据完整性异常
     * @param request 请求
     * @return 标准错误响应
     */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiResponse<Void>> handleDataIntegrity(DataIntegrityViolationException ex,
                                                                 HttpServletRequest request) {
        log.warn("数据完整性冲突，traceId={}，uri={}，cause={}",
                TraceContext.get(), request.getRequestURI(), rootMessage(ex));
        return build(ErrorCode.CONFLICT, "数据已存在或状态已变更，请刷新后重试",
                ErrorCode.CONFLICT.getHttpStatus());
    }

    /**
     * 处理乐观锁冲突（并发修改同一条记录）。
     *
     * @param ex      乐观锁异常
     * @param request 请求
     * @return 标准错误响应
     */
    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ResponseEntity<ApiResponse<Void>> handleOptimisticLock(OptimisticLockingFailureException ex,
                                                                  HttpServletRequest request) {
        log.warn("乐观锁冲突，traceId={}，uri={}，message={}",
                TraceContext.get(), request.getRequestURI(), ex.getMessage());
        return build(ErrorCode.CONFLICT, "数据已被其他操作修改，请刷新后重试",
                ErrorCode.CONFLICT.getHttpStatus());
    }

    /**
     * 兜底异常处理。
     *
     * @param ex      未捕获异常
     * @param request 请求
     * @return 标准错误响应
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleException(Exception ex, HttpServletRequest request) {
        log.error("未捕获异常，traceId={}，uri={}", TraceContext.get(), request.getRequestURI(), ex);
        return build(ErrorCode.SYSTEM_ERROR, ErrorCode.SYSTEM_ERROR.getMessage(),
                ErrorCode.SYSTEM_ERROR.getHttpStatus());
    }

    private String rootMessage(Throwable ex) {
        Throwable current = ex;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return current.getMessage();
    }

    private String formatFieldError(FieldError fieldError) {
        return fieldError.getField() + ": " + fieldError.getDefaultMessage();
    }

    private String formatViolation(ConstraintViolation<?> violation) {
        return violation.getPropertyPath() + ": " + violation.getMessage();
    }

    private ResponseEntity<ApiResponse<Void>> build(ErrorCode errorCode, String message, int httpStatus) {
        return ResponseEntity.status(HttpStatus.valueOf(httpStatus))
                .body(ApiResponse.failure(errorCode.getCode(), message));
    }
}
