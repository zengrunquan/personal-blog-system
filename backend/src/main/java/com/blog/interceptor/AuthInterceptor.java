package com.blog.interceptor;

import com.blog.api.response.ApiResponse;
import com.blog.api.security.CurrentPrincipal;
import com.blog.common.ErrorCode;
import com.blog.entity.User;
import com.blog.exception.BusinessException;
import com.blog.security.JwtPrincipal;
import com.blog.security.JwtTokenProvider;
import com.blog.service.OnlineUserService;
import com.blog.service.TokenBlacklistService;
import com.blog.service.UserService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.exceptions.PersistenceException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * 基于 JWT Bearer 令牌的认证与双角色权限拦截器。
 * <p>
 * 拦截流程：
 * <ol>
 *     <li>直接放行 CORS {@code OPTIONS} 预检请求；</li>
 *     <li>解析 {@code Authorization: Bearer <token>}，校验签名与有效期；</li>
 *     <li>检查 {@link TokenBlacklistService}（Redis 优先，无 Redis 自动降级本地 TTL）；</li>
 *     <li>通过 {@link UserService#findForSession(Integer)} 实时核验数据库 {@code status=1}、
 *     {@code auth_version} 与当前角色 {@code role}，确保禁号、删号与降权立即生效；</li>
 *     <li>区分公开接口（非法/失效令牌按访客放行）、登录接口（401）与管理员接口（403）。</li>
 * </ol>
 */
@Component
public class AuthInterceptor implements HandlerInterceptor {

    private static final Logger LOGGER = LoggerFactory.getLogger(AuthInterceptor.class);

    private final JwtTokenProvider jwtTokenProvider;
    private final TokenBlacklistService tokenBlacklistService;
    private final UserService userService;
    private final ObjectMapper objectMapper;
    private final OnlineUserService onlineUserService;

    @Autowired
    public AuthInterceptor(
            JwtTokenProvider jwtTokenProvider,
            TokenBlacklistService tokenBlacklistService,
            UserService userService,
            ObjectMapper objectMapper,
            @Nullable OnlineUserService onlineUserService
    ) {
        this.jwtTokenProvider = Objects.requireNonNull(jwtTokenProvider, "jwtTokenProvider 不能为空");
        this.tokenBlacklistService = Objects.requireNonNull(
                tokenBlacklistService, "tokenBlacklistService 不能为空"
        );
        this.userService = Objects.requireNonNull(userService, "userService 不能为空");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper 不能为空");
        this.onlineUserService = onlineUserService;
    }

    public AuthInterceptor(
            JwtTokenProvider jwtTokenProvider,
            TokenBlacklistService tokenBlacklistService,
            UserService userService,
            ObjectMapper objectMapper
    ) {
        this(jwtTokenProvider, tokenBlacklistService, userService, objectMapper, null);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws Exception {
        String method = request.getMethod();
        if ("OPTIONS".equalsIgnoreCase(method)) {
            return true;
        }

        String path = resolveApplicationPath(request);
        boolean requiresAuth = requiresAuthentication(path, method);
        boolean requiresAdmin = requiresAdmin(path);

        String rawAuthHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
        String token = jwtTokenProvider.resolveBearerToken(rawAuthHeader);

        if (token != null) {
            JwtPrincipal principal;
            try {
                principal = jwtTokenProvider.parseToken(token);
            } catch (BusinessException e) {
                if (requiresAuth) {
                    writeError(response, e.getErrorCode(), e.getMessage());
                    return false;
                }
                return true;
            }

            if (tokenBlacklistService.isBlacklisted(token)) {
                LOGGER.info(
                        "[AuthInterceptor] 拦截已注销的黑名单令牌，userId={}，method={}，path={}",
                        principal.getUserId(),
                        method,
                        path
                );
                if (requiresAuth) {
                    writeError(response, ErrorCode.AUTH_REQUIRED, ErrorCode.AUTH_REQUIRED.getDefaultMessage());
                    return false;
                }
                return true;
            }

            User currentUser;
            try {
                currentUser = userService.findForSession(principal.getUserId());
            } catch (DataAccessException | PersistenceException e) {
                // 数据库核验失败时绝不静默降级或放行受保护请求，返回 503 由客户端稍后重试。
                LOGGER.error(
                        "[AuthInterceptor] 实时核验账号状态失败，userId={}，method={}，path={}",
                        principal.getUserId(),
                        method,
                        path,
                        e
                );
                writeError(
                        response,
                        ErrorCode.AUTH_CHECK_UNAVAILABLE,
                        ErrorCode.AUTH_CHECK_UNAVAILABLE.getDefaultMessage()
                );
                return false;
            }

            if (!jwtTokenProvider.matchesUserAuthVersion(principal, currentUser)) {
                LOGGER.info(
                        "[AuthInterceptor] 令牌实时撤权生效（账号不存在、已禁用或认证版本变更），userId={}，tokenVersion={}，path={}",
                        principal.getUserId(),
                        principal.getAuthVersion(),
                        path
                );
                if (requiresAuth) {
                    writeError(response, ErrorCode.AUTH_REQUIRED, ErrorCode.AUTH_REQUIRED.getDefaultMessage());
                    return false;
                }
                return true;
            }

            // 下游仅读取本次经数据库实时核验的权威用户实体，不信任令牌中的静态角色或资料快照。
            CurrentPrincipal.set(request, currentUser, token);
            if (onlineUserService != null) {
                onlineUserService.markOnline(currentUser.getId());
            }
        }

        User authenticatedUser = CurrentPrincipal.optional(request);
        if (requiresAuth && authenticatedUser == null) {
            writeError(response, ErrorCode.AUTH_REQUIRED, ErrorCode.AUTH_REQUIRED.getDefaultMessage());
            return false;
        }

        if (requiresAdmin) {
            if (authenticatedUser == null) {
                writeError(response, ErrorCode.AUTH_REQUIRED, ErrorCode.AUTH_REQUIRED.getDefaultMessage());
                return false;
            }
            if (!authenticatedUser.isAdmin()) {
                LOGGER.warn(
                        "[AuthInterceptor] 普通用户越权访问管理员接口，userId={}，role={}，method={}，path={}",
                        authenticatedUser.getId(),
                        authenticatedUser.getRole(),
                        method,
                        path
                );
                writeError(response, ErrorCode.ADMIN_REQUIRED, ErrorCode.ADMIN_REQUIRED.getDefaultMessage());
                return false;
            }
        }

        return true;
    }

    /**
     * 判断目标路径与 HTTP 方法是否要求必须已登录。
     *
     * @param path   归一化后的应用相对路径
     * @param method HTTP 请求方法
     * @return 必须登录返回 {@code true}，允许匿名访问返回 {@code false}
     */
    boolean requiresAuthentication(String path, String method) {
        if ("/api/auth/logout".equals(path)) {
            return true;
        }
        if (matchesPrefix(path, "/api/me")) {
            return true;
        }
        if (matchesPrefix(path, "/api/uploads")) {
            return true;
        }
        if (matchesPrefix(path, "/api/files")) {
            return true;
        }
        if (matchesPrefix(path, "/api/admin")) {
            return true;
        }
        if (matchesPrefix(path, "/api/comments")) {
            return true;
        }
        return matchesPrefix(path, "/api/articles") && isWriteMethod(method);
    }

    /**
     * 判断目标路径是否仅允许管理员角色（{@code role=1}）访问。
     *
     * @param path 归一化后的应用相对路径
     * @return 管理后台接口返回 {@code true}
     */
    boolean requiresAdmin(String path) {
        return matchesPrefix(path, "/api/admin");
    }

    private static boolean matchesPrefix(String path, String prefix) {
        return prefix.equals(path) || path.startsWith(prefix + "/");
    }

    private static boolean isWriteMethod(String method) {
        return "POST".equalsIgnoreCase(method)
                || "PUT".equalsIgnoreCase(method)
                || "PATCH".equalsIgnoreCase(method)
                || "DELETE".equalsIgnoreCase(method);
    }

    private static String resolveApplicationPath(HttpServletRequest request) {
        String uri = request.getRequestURI();
        if (uri == null || uri.isEmpty()) {
            return "";
        }
        String contextPath = request.getContextPath();
        String path = (contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath))
                ? uri.substring(contextPath.length())
                : uri;
        // 折叠连续斜杠并去除尾部斜杠，防止 //api/admin 或 /api/admin/ 绕过路径前缀判断。
        path = path.replaceAll("/{2,}", "/");
        while (path.length() > 1 && path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        return path;
    }

    private void writeError(HttpServletResponse response, ErrorCode errorCode, String message)
            throws IOException {
        response.setStatus(errorCode.getStatus());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE + ";charset=UTF-8");
        String body = objectMapper.writeValueAsString(ApiResponse.error(errorCode, message));
        response.getWriter().write(body);
        response.getWriter().flush();
    }
}
