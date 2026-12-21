package com.blog.common;

import org.springframework.http.HttpStatus;

/**
 * 全局统一错误码枚举。
 * <p>
 * 集中维护 RESTful API 的 HTTP 状态码、稳定机器错误码与默认中文提示，
 * 避免在控制器、拦截器与异常处理器中散落硬编码字符串或状态码。
 */
public enum ErrorCode {

    /** 通用请求参数错误 */
    BAD_REQUEST(HttpStatus.BAD_REQUEST, "BAD_REQUEST", "请求参数不合法"),

    /** 请求体 JSON 缺失或语法错误 */
    INVALID_JSON(HttpStatus.BAD_REQUEST, "INVALID_JSON", "请求内容不是有效的 JSON"),

    /** 表单、路径、分页（10.15）或批量入参（10.16）校验失败 */
    VALIDATION_ERROR(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "参数校验失败"),

    /** 附件或媒体文件名非法 */
    INVALID_FILE_NAME(HttpStatus.BAD_REQUEST, "INVALID_FILE_NAME", "文件名不合法"),

    /** 草稿文章不允许发表评论（10.14） */
    DRAFT_COMMENT_FORBIDDEN(HttpStatus.BAD_REQUEST, "DRAFT_COMMENT_FORBIDDEN", "草稿文章禁止发表评论"),

    /** 业务更新操作未生效 */
    UPDATE_FAILED(HttpStatus.BAD_REQUEST, "UPDATE_FAILED", "更新操作失败"),

    /** 业务删除操作未生效 */
    DELETE_FAILED(HttpStatus.BAD_REQUEST, "DELETE_FAILED", "删除操作失败"),

    /** 未登录、已注销、账号被禁用/删除或认证版本已失效 */
    AUTH_REQUIRED(HttpStatus.UNAUTHORIZED, "AUTH_REQUIRED", "登录状态已失效，请重新登录"),

    /** 登录凭证校验失败 */
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "用户名或密码错误，或账号已被禁用"),

    /** JWT 签名、格式或必需声明无效 */
    TOKEN_INVALID(HttpStatus.UNAUTHORIZED, "TOKEN_INVALID", "访问令牌无效，请重新登录"),

    /** JWT 已超过有效期 */
    TOKEN_EXPIRED(HttpStatus.UNAUTHORIZED, "TOKEN_EXPIRED", "访问令牌已过期，请重新登录"),

    /** 已登录但无权操作目标资源 */
    FORBIDDEN(HttpStatus.FORBIDDEN, "FORBIDDEN", "没有权限执行该操作"),

    /** 需要管理员角色（role=1） */
    ADMIN_REQUIRED(HttpStatus.FORBIDDEN, "ADMIN_REQUIRED", "当前账号没有管理员权限"),

    /** 目标资源或接口不存在 */
    NOT_FOUND(HttpStatus.NOT_FOUND, "NOT_FOUND", "请求的资源不存在"),

    /** HTTP 请求方法不被目标接口支持 */
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED", "不支持的请求方法"),

    /** 唯一键冲突或业务状态冲突 */
    CONFLICT(HttpStatus.CONFLICT, "CONFLICT", "数据已存在或状态冲突"),

    /** 上传文件超出单文件或总请求体限制 */
    FILE_TOO_LARGE(HttpStatus.PAYLOAD_TOO_LARGE, "FILE_TOO_LARGE", "上传文件大小超出限制"),

    /** 服务端未预期内部错误 */
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "服务暂时不可用，请稍后重试"),

    /** 数据库持久化或查询执行失败（D-01） */
    DATABASE_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "DATABASE_ERROR", "数据库处理异常，请稍后重试"),

    /** 底层数据库或外部依赖瞬时不可用（D-01） */
    SERVICE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE", "数据库服务暂时不可用，请稍后重试"),

    /** 拦截器实时核验账号状态与 auth_version 时数据库不可用 */
    AUTH_CHECK_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "AUTH_CHECK_UNAVAILABLE", "账号状态暂时无法核验，请稍后重试");

    private final HttpStatus httpStatus;
    private final String code;
    private final String defaultMessage;

    ErrorCode(HttpStatus httpStatus, String code, String defaultMessage) {
        this.httpStatus = httpStatus;
        this.code = code;
        this.defaultMessage = defaultMessage;
    }

    /**
     * 获取对应的 Spring {@link HttpStatus}。
     *
     * @return HTTP 状态枚举
     */
    public HttpStatus getHttpStatus() {
        return httpStatus;
    }

    /**
     * 获取 HTTP 状态码数值。
     *
     * @return HTTP 状态码（如 400、401、403、404、500、503）
     */
    public int getStatus() {
        return httpStatus.value();
    }

    /**
     * 获取对外暴露的稳定错误码标识。
     *
     * @return 错误码字符串
     */
    public String getCode() {
        return code;
    }

    /**
     * 获取默认中文错误提示。
     *
     * @return 默认提示信息
     */
    public String getDefaultMessage() {
        return defaultMessage;
    }

    /**
     * 根据错误码字符串反查枚举项。
     *
     * @param code 错误码字符串
     * @return 匹配的枚举项，未匹配时返回 {@code null}
     */
    public static ErrorCode fromCode(String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        for (ErrorCode value : values()) {
            if (value.code.equals(code)) {
                return value;
            }
        }
        return null;
    }
}
