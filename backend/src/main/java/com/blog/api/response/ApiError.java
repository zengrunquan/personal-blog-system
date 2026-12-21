package com.blog.api.response;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.Map;

/**
 * 统一失败响应中的错误详情结构。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public final class ApiError {

    private final String code;
    private final String message;
    private final Map<String, String> fieldErrors;

    public ApiError(String code, String message, Map<String, String> fieldErrors) {
        this.code = code;
        this.message = message;
        this.fieldErrors = fieldErrors;
    }

    public String getCode() {
        return code;
    }

    public String getMessage() {
        return message;
    }

    public Map<String, String> getFieldErrors() {
        return fieldErrors;
    }
}
