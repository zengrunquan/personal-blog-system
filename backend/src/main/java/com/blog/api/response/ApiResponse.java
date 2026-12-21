package com.blog.api.response;

import com.blog.common.ErrorCode;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.Map;
import java.util.Objects;

/**
 * 全局统一 JSON 响应包装类。
 * <p>
 * 保持与前端既有契约兼容：成功响应包含 {@code success=true}、{@code data} 与可选 {@code message}；
 * 失败响应包含 {@code success=false} 与结构化 {@code error}（含错误码、提示与可选字段错误）。
 *
 * @param <T> 业务响应载荷类型
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public final class ApiResponse<T> {

    private final boolean success;
    private final T data;
    private final String message;
    private final ApiError error;

    private ApiResponse(boolean success, T data, String message, ApiError error) {
        this.success = success;
        this.data = data;
        this.message = message;
        this.error = error;
    }

    public static <T> ApiResponse<T> success(T data) {
        return new ApiResponse<>(true, data, null, null);
    }

    public static <T> ApiResponse<T> success(T data, String message) {
        return new ApiResponse<>(true, data, message, null);
    }

    public static <T> ApiResponse<T> error(ErrorCode errorCode) {
        Objects.requireNonNull(errorCode, "errorCode 不能为空");
        return error(errorCode.getCode(), errorCode.getDefaultMessage(), null);
    }

    public static <T> ApiResponse<T> error(ErrorCode errorCode, String message) {
        Objects.requireNonNull(errorCode, "errorCode 不能为空");
        String resolvedMessage = (message == null || message.isBlank())
                ? errorCode.getDefaultMessage()
                : message;
        return error(errorCode.getCode(), resolvedMessage, null);
    }

    public static <T> ApiResponse<T> error(
            ErrorCode errorCode,
            String message,
            Map<String, String> fieldErrors
    ) {
        Objects.requireNonNull(errorCode, "errorCode 不能为空");
        String resolvedMessage = (message == null || message.isBlank())
                ? errorCode.getDefaultMessage()
                : message;
        return error(errorCode.getCode(), resolvedMessage, fieldErrors);
    }

    public static <T> ApiResponse<T> error(String code, String message) {
        return error(code, message, null);
    }

    public static <T> ApiResponse<T> error(
            String code,
            String message,
            Map<String, String> fieldErrors
    ) {
        return new ApiResponse<>(false, null, null, new ApiError(code, message, fieldErrors));
    }

    public boolean isSuccess() {
        return success;
    }

    public T getData() {
        return data;
    }

    public String getMessage() {
        return message;
    }

    public ApiError getError() {
        return error;
    }
}
