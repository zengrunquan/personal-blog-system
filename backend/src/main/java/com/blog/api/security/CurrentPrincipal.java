package com.blog.api.security;

import com.blog.common.ErrorCode;
import com.blog.entity.User;
import com.blog.exception.BusinessException;

import javax.servlet.http.HttpServletRequest;
import java.util.Objects;

/**
 * 当前请求已通过 JWT 拦截器实时复核的认证主体访问工具。
 * <p>
 * 认证结果绑定在当前 {@link HttpServletRequest} 属性中，不依赖 {@code HttpSession}
 * 或 {@code ThreadLocal}，避免容器线程池复用造成身份串扰。
 */
public final class CurrentPrincipal {

    /** 存放当前已核验用户实体的请求属性键 */
    public static final String REQUEST_ATTRIBUTE = CurrentPrincipal.class.getName() + ".user";

    /** 存放当前已核验原始 Bearer 令牌的请求属性键（供注销接口加入黑名单） */
    public static final String TOKEN_ATTRIBUTE = CurrentPrincipal.class.getName() + ".token";

    private CurrentPrincipal() {
    }

    /**
     * 将已核验的用户实体与原始令牌绑定到当前请求。
     *
     * @param request 当前 HTTP 请求
     * @param user    经数据库实时核验的启用态用户实体
     * @param token   原始 JWT 访问令牌
     */
    public static void set(HttpServletRequest request, User user, String token) {
        Objects.requireNonNull(request, "request 不能为空");
        Objects.requireNonNull(user, "user 不能为空");
        request.setAttribute(REQUEST_ATTRIBUTE, user);
        if (token != null && !token.isBlank()) {
            request.setAttribute(TOKEN_ATTRIBUTE, token);
        }
    }

    /**
     * 获取当前请求已核验的用户；未登录或公开访客请求返回 {@code null}。
     *
     * @param request 当前 HTTP 请求
     * @return 当前用户实体或 {@code null}
     */
    public static User optional(HttpServletRequest request) {
        if (request == null) {
            return null;
        }
        Object user = request.getAttribute(REQUEST_ATTRIBUTE);
        return user instanceof User ? (User) user : null;
    }

    /**
     * 获取当前请求已核验的用户；未登录时抛出 401 {@link BusinessException}。
     *
     * @param request 当前 HTTP 请求
     * @return 当前用户实体
     */
    public static User require(HttpServletRequest request) {
        User user = optional(request);
        if (user == null) {
            throw new BusinessException(ErrorCode.AUTH_REQUIRED);
        }
        return user;
    }

    /**
     * 获取当前请求已核验的原始 JWT 访问令牌。
     *
     * @param request 当前 HTTP 请求
     * @return 原始 JWT 字符串，不存在时返回 {@code null}
     */
    public static String token(HttpServletRequest request) {
        if (request == null) {
            return null;
        }
        Object token = request.getAttribute(TOKEN_ATTRIBUTE);
        return token instanceof String ? (String) token : null;
    }
}
