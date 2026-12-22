package com.blog.controller;

import com.blog.api.response.ApiResponse;
import com.blog.api.security.CurrentPrincipal;
import com.blog.common.ErrorCode;
import com.blog.dto.LoginRequest;
import com.blog.dto.RegisterRequest;
import com.blog.entity.User;
import com.blog.exception.BusinessException;
import com.blog.security.JwtTokenProvider;
import com.blog.service.OnlineUserService;
import com.blog.service.TokenBlacklistService;
import com.blog.service.UserService;
import com.blog.vo.AuthTokenVo;
import com.blog.vo.SessionVo;
import com.blog.vo.VoMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.lang.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;
import javax.validation.Valid;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;

/**
 * 认证与会话管理控制器。
 * <p>
 * 提供注册、JWT 登录签发、注销拉黑、当前登录态查询与用户名可用性检查接口。
 */
@RestController
@RequestMapping("/api/auth")
@Tag(name = "认证接口", description = "用户注册、JWT 登录、注销与会话状态查询")
public class AuthController {

    private static final Logger LOGGER = LoggerFactory.getLogger(AuthController.class);

    private final UserService userService;
    private final JwtTokenProvider jwtTokenProvider;
    private final TokenBlacklistService tokenBlacklistService;
    private final OnlineUserService onlineUserService;

    @Autowired
    public AuthController(
            UserService userService,
            JwtTokenProvider jwtTokenProvider,
            TokenBlacklistService tokenBlacklistService,
            @Nullable OnlineUserService onlineUserService
    ) {
        this.userService = Objects.requireNonNull(userService, "userService 不能为空");
        this.jwtTokenProvider = Objects.requireNonNull(jwtTokenProvider, "jwtTokenProvider 不能为空");
        this.tokenBlacklistService = Objects.requireNonNull(
                tokenBlacklistService, "tokenBlacklistService 不能为空"
        );
        this.onlineUserService = onlineUserService;
    }

    /**
     * 查询当前请求对应的登录会话状态（匿名访问稳定返回 {@code user: null}）。
     *
     * @param request 当前 HTTP 请求
     * @return 当前认证状态与脱敏用户信息
     */
    @GetMapping("/session")
    @Operation(summary = "查询当前会话状态")
    public ApiResponse<SessionVo> session(HttpServletRequest request) {
        User loginUser = CurrentPrincipal.optional(request);
        SessionVo vo = new SessionVo(loginUser != null, VoMapper.toUserVo(loginUser));
        return ApiResponse.success(vo);
    }

    /**
     * 无副作用检查用户名是否可供注册。
     *
     * @param username 待检查用户名
     * @return 可用性标识
     */
    @GetMapping("/check-username")
    @Operation(summary = "检查用户名是否可用")
    public ApiResponse<Map<String, Boolean>> checkUsername(
            @RequestParam(required = false) String username
    ) {
        boolean available = username != null
                && !username.isBlank()
                && !userService.usernameExists(username.trim());
        return ApiResponse.success(Map.of("available", available));
    }

    /**
     * 验证用户名与密码并签发 JWT Bearer 访问令牌。
     *
     * @param body 登录请求体
     * @return JWT 令牌、有效期与脱敏用户信息
     */
    @PostMapping("/login")
    @Operation(summary = "用户登录并获取 JWT 令牌")
    public ApiResponse<AuthTokenVo> login(@Valid @RequestBody LoginRequest body) {
        String trimmedUsername = body.getUsername().trim();
        User user = userService.login(trimmedUsername, body.getPassword());
        if (user == null) {
            LOGGER.warn("[AuthController#login] 登录凭证校验失败，username={}", trimmedUsername);
            throw new BusinessException(ErrorCode.INVALID_CREDENTIALS);
        }
        String token = jwtTokenProvider.generateToken(user);
        if (onlineUserService != null) {
            onlineUserService.markOnline(user.getId());
        }
        AuthTokenVo vo = new AuthTokenVo(
                token,
                jwtTokenProvider.getExpireSeconds(),
                VoMapper.toUserVo(user)
        );
        LOGGER.info("[AuthController#login] 用户登录成功，userId={}，role={}", user.getId(), user.getRole());
        return ApiResponse.success(vo, "登录成功");
    }

    /**
     * 注册新普通用户账号。
     *
     * @param body 注册请求体
     * @return 注册成功的用户名
     */
    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "注册新用户")
    public ApiResponse<Map<String, String>> register(@Valid @RequestBody RegisterRequest body) {
        String username = body.getUsername().trim();
        String result = userService.register(
                username,
                body.getPassword(),
                body.getNickname().trim(),
                body.getEmail().trim()
        );
        if (result != null) {
            throw BusinessException.validation(resolveRegisterErrorField(result), result);
        }
        LOGGER.info("[AuthController#register] 新用户注册成功，username={}", username);
        return ApiResponse.success(Map.of("username", username), "注册成功，请登录");
    }

    /**
     * 注销当前登录令牌并将其加入黑名单，确保后续同令牌立即返回 401。
     *
     * @param request 当前 HTTP 请求
     * @return 注销状态
     */
    @PostMapping("/logout")
    @Operation(summary = "注销当前访问令牌")
    public ApiResponse<Map<String, Boolean>> logout(HttpServletRequest request) {
        User currentUser = CurrentPrincipal.require(request);
        String token = CurrentPrincipal.token(request);
        if (token == null) {
            token = jwtTokenProvider.resolveBearerToken(request);
        }
        if (token != null) {
            Duration remainingTtl = jwtTokenProvider.getRemainingTtl(token);
            tokenBlacklistService.blacklist(token, remainingTtl);
        }
        if (onlineUserService != null) {
            onlineUserService.markOffline(currentUser.getId());
        }
        LOGGER.info("[AuthController#logout] 用户已安全退出，userId={}", currentUser.getId());
        return ApiResponse.success(Map.of("authenticated", false), "已安全退出");
    }

    private static String resolveRegisterErrorField(String message) {
        if (message.contains("密码")) {
            return "password";
        }
        if (message.contains("昵称")) {
            return "nickname";
        }
        if (message.contains("邮箱")) {
            return "email";
        }
        return "username";
    }
}
