package com.blog.exception;

import com.blog.common.ErrorCode;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * 统一业务异常。
 * <p>
 * 携带结构化 {@link ErrorCode} 与可选字段级错误映射 {@code fieldErrors}，
 * 由 {@link GlobalExceptionHandler} 统一转换为标准 {@link com.blog.api.response.ApiResponse} 错误响应。
 */
public class BusinessException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final ErrorCode errorCode;
    private final Map<String, String> fieldErrors;

    /**
     * 使用错误码默认文案构造业务异常。
     *
     * @param errorCode 全局错误码
     */
    public BusinessException(ErrorCode errorCode) {
        this(errorCode, null, null, null);
    }

    /**
     * 使用自定义错误提示构造业务异常。
     *
     * @param errorCode 全局错误码
     * @param message   自定义提示，为空时回退至错误码默认提示
     */
    public BusinessException(ErrorCode errorCode, String message) {
        this(errorCode, message, null, null);
    }

    /**
     * 使用自定义错误提示与字段级错误映射构造业务异常。
     *
     * @param errorCode   全局错误码
     * @param message     自定义提示，为空时回退至错误码默认提示
     * @param fieldErrors 字段级校验错误映射，可为空
     */
    public BusinessException(ErrorCode errorCode, String message, Map<String, String> fieldErrors) {
        this(errorCode, message, fieldErrors, null);
    }

    /**
     * 使用自定义错误提示与底层原因异常构造业务异常。
     *
     * @param errorCode 全局错误码
     * @param message   自定义提示，为空时回退至错误码默认提示
     * @param cause     原始异常
     */
    public BusinessException(ErrorCode errorCode, String message, Throwable cause) {
        this(errorCode, message, null, cause);
    }

    /**
     * 完整构造方法。
     *
     * @param errorCode   全局错误码
     * @param message     自定义提示，为空时回退至错误码默认提示
     * @param fieldErrors 字段级校验错误映射，可为空
     * @param cause       原始异常，可为空
     */
    public BusinessException(
            ErrorCode errorCode,
            String message,
            Map<String, String> fieldErrors,
            Throwable cause
    ) {
        super(resolveMessage(errorCode, message), cause);
        this.errorCode = Objects.requireNonNull(errorCode, "errorCode 不能为空");
        this.fieldErrors = copyFieldErrors(fieldErrors);
    }

    /**
     * 快捷构造单字段参数校验失败异常。
     *
     * @param field   错误字段名
     * @param message 字段校验提示
     * @return 400 {@link ErrorCode#VALIDATION_ERROR} 异常
     */
    public static BusinessException validation(String field, String message) {
        String resolvedMessage = (message == null || message.isBlank())
                ? ErrorCode.VALIDATION_ERROR.getDefaultMessage()
                : message;
        return new BusinessException(
                ErrorCode.VALIDATION_ERROR,
                resolvedMessage,
                Collections.singletonMap(field, resolvedMessage)
        );
    }

    /**
     * 快捷构造多字段参数校验失败异常。
     *
     * @param fieldErrors 字段错误映射
     * @return 400 {@link ErrorCode#VALIDATION_ERROR} 异常
     */
    public static BusinessException validation(Map<String, String> fieldErrors) {
        return new BusinessException(
                ErrorCode.VALIDATION_ERROR,
                ErrorCode.VALIDATION_ERROR.getDefaultMessage(),
                fieldErrors
        );
    }

    /**
     * 快捷构造资源不存在异常。
     *
     * @param message 错误提示
     * @return 404 {@link ErrorCode#NOT_FOUND} 异常
     */
    public static BusinessException notFound(String message) {
        return new BusinessException(ErrorCode.NOT_FOUND, message);
    }

    /**
     * 快捷构造权限不足异常。
     *
     * @param message 错误提示
     * @return 403 {@link ErrorCode#FORBIDDEN} 异常
     */
    public static BusinessException forbidden(String message) {
        return new BusinessException(ErrorCode.FORBIDDEN, message);
    }

    /**
     * 快捷构造未认证异常。
     *
     * @param message 错误提示
     * @return 401 {@link ErrorCode#AUTH_REQUIRED} 异常
     */
    public static BusinessException unauthorized(String message) {
        return new BusinessException(ErrorCode.AUTH_REQUIRED, message);
    }

    /**
     * 获取结构化错误码枚举。
     *
     * @return 错误码枚举
     */
    public ErrorCode getErrorCode() {
        return errorCode;
    }

    /**
     * 获取对应 HTTP 状态码。
     *
     * @return HTTP 状态码
     */
    public int getStatus() {
        return errorCode.getStatus();
    }

    /**
     * 获取对外暴露的错误码字符串。
     *
     * @return 错误码字符串
     */
    public String getCode() {
        return errorCode.getCode();
    }

    /**
     * 获取不可变字段错误映射。
     *
     * @return 字段错误映射，无字段级错误时返回 {@code null}
     */
    public Map<String, String> getFieldErrors() {
        return fieldErrors;
    }

    private static String resolveMessage(ErrorCode errorCode, String message) {
        Objects.requireNonNull(errorCode, "errorCode 不能为空");
        return (message == null || message.isBlank()) ? errorCode.getDefaultMessage() : message;
    }

    private static Map<String, String> copyFieldErrors(Map<String, String> source) {
        if (source == null || source.isEmpty()) {
            return null;
        }
        return Collections.unmodifiableMap(new LinkedHashMap<>(source));
    }
}
