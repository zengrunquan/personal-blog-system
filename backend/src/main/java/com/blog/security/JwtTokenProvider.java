package com.blog.security;

import com.blog.common.ErrorCode;
import com.blog.entity.User;
import com.blog.exception.BusinessException;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import javax.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Objects;
import java.util.UUID;

/**
 * 基于 {@code jjwt 0.11.5} 的 JWT 令牌签发、解析、剩余有效期计算与认证版本核验组件。
 * <p>
 * 令牌采用 HMAC-SHA256 签名并携带 {@code user.auth_version} 声明；
 * 结合 {@link com.blog.service.TokenBlacklistService} 与数据库实时状态复核，实现注销即失效与禁号/删号实时撤权。
 */
@Component
public class JwtTokenProvider {

    /** Bearer 请求头前缀 */
    public static final String BEARER_PREFIX = "Bearer ";

    private static final Logger LOGGER = LoggerFactory.getLogger(JwtTokenProvider.class);
    private static final int MIN_SECRET_BYTES = 32;
    private static final String CLAIM_USER_ID = "uid";
    private static final String CLAIM_USERNAME = "username";
    private static final String CLAIM_ROLE = "role";
    private static final String CLAIM_AUTH_VERSION = "authVersion";

    private final SecretKey signingKey;
    private final long expireSeconds;
    private final Clock clock;
    private final JwtParser jwtParser;

    /**
     * 构造 JWT 令牌提供器并校验密钥强度与有效期配置。
     *
     * @param secret        HS256 签名密钥（UTF-8 字节长度不得少于 32 字节）
     * @param expireSeconds 令牌默认有效期（秒，必须大于 0）
     * @param clock         系统时钟（便于测试注入确定性时间）
     */
    @Autowired
    public JwtTokenProvider(
            @Value("${blog.jwt.secret}") String secret,
            @Value("${blog.jwt.expire-seconds:86400}") long expireSeconds,
            Clock clock
    ) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalArgumentException("blog.jwt.secret 不能为空");
        }
        byte[] keyBytes = secret.getBytes(StandardCharsets.UTF_8);
        if (keyBytes.length < MIN_SECRET_BYTES) {
            throw new IllegalArgumentException(
                    "blog.jwt.secret 长度至少需要 " + MIN_SECRET_BYTES + " 字节以满足 HS256 安全强度"
            );
        }
        if (expireSeconds <= 0) {
            throw new IllegalArgumentException("blog.jwt.expire-seconds 必须大于 0，实际值=" + expireSeconds);
        }
        this.signingKey = Keys.hmacShaKeyFor(keyBytes);
        this.expireSeconds = expireSeconds;
        this.clock = Objects.requireNonNull(clock, "clock 不能为空");
        this.jwtParser = Jwts.parserBuilder()
                .setSigningKey(this.signingKey)
                .setClock(() -> Date.from(this.clock.instant()))
                .build();
    }

    /**
     * 为已认证用户签发 JWT 访问令牌。
     *
     * @param user 已登录用户实体（必须包含有效 {@code id}、{@code username} 与 {@code authVersion}）
     * @return 紧凑格式 JWT 字符串
     */
    public String generateToken(User user) {
        Objects.requireNonNull(user, "user 不能为空");
        if (user.getId() == null || user.getId() <= 0) {
            throw new IllegalArgumentException("签发 JWT 时用户 ID 必须为正整数");
        }
        if (user.getUsername() == null || user.getUsername().isBlank()) {
            throw new IllegalArgumentException("签发 JWT 时用户名不能为空");
        }
        if (user.getAuthVersion() == null) {
            throw new IllegalArgumentException("签发 JWT 时用户 authVersion 不能为空");
        }

        Instant now = clock.instant();
        Instant expiresAt = now.plusSeconds(expireSeconds);
        int role = user.getRole() != null ? user.getRole() : 0;

        String token = Jwts.builder()
                .setId(UUID.randomUUID().toString())
                .setSubject(String.valueOf(user.getId()))
                .setIssuedAt(Date.from(now))
                .setExpiration(Date.from(expiresAt))
                .claim(CLAIM_USER_ID, user.getId())
                .claim(CLAIM_USERNAME, user.getUsername())
                .claim(CLAIM_ROLE, role)
                .claim(CLAIM_AUTH_VERSION, user.getAuthVersion())
                .signWith(signingKey, SignatureAlgorithm.HS256)
                .compact();

        LOGGER.debug(
                "[JwtTokenProvider#generateToken] 已签发访问令牌，userId={}，role={}，authVersion={}，expireSeconds={}",
                user.getId(),
                role,
                user.getAuthVersion(),
                expireSeconds
        );
        return token;
    }

    /**
     * 解析并验签 JWT 字符串，提取结构化主体信息。
     *
     * @param token 原始 JWT 字符串（不含 {@code Bearer } 前缀）
     * @return 解析后的 {@link JwtPrincipal}
     * @throws BusinessException 令牌过期抛出 {@link ErrorCode#TOKEN_EXPIRED}，格式/签名/声明无效抛出 {@link ErrorCode#TOKEN_INVALID}
     */
    public JwtPrincipal parseToken(String token) {
        if (token == null || token.isBlank()) {
            throw new BusinessException(ErrorCode.TOKEN_INVALID);
        }
        try {
            Jws<Claims> parsed = jwtParser.parseClaimsJws(token.trim());
            Claims claims = parsed.getBody();

            Integer userId = extractPositiveInt(claims.get(CLAIM_USER_ID));
            Integer subjectId = parsePositiveInt(claims.getSubject());
            if (userId == null || subjectId == null || !userId.equals(subjectId)) {
                throw new BusinessException(ErrorCode.TOKEN_INVALID);
            }

            Object usernameRaw = claims.get(CLAIM_USERNAME);
            if (!(usernameRaw instanceof String) || ((String) usernameRaw).isBlank()) {
                throw new BusinessException(ErrorCode.TOKEN_INVALID);
            }

            Long authVersion = extractLong(claims.get(CLAIM_AUTH_VERSION));
            if (authVersion == null) {
                throw new BusinessException(ErrorCode.TOKEN_INVALID);
            }

            Integer role = extractIntOrDefault(claims.get(CLAIM_ROLE), 0);
            if (role == null) {
                throw new BusinessException(ErrorCode.TOKEN_INVALID);
            }

            Date issuedAt = claims.getIssuedAt();
            Date expiration = claims.getExpiration();
            if (issuedAt == null || expiration == null) {
                throw new BusinessException(ErrorCode.TOKEN_INVALID);
            }

            return new JwtPrincipal(
                    userId,
                    (String) usernameRaw,
                    role,
                    authVersion,
                    claims.getId(),
                    issuedAt.toInstant(),
                    expiration.toInstant()
            );
        } catch (ExpiredJwtException e) {
            LOGGER.debug("[JwtTokenProvider#parseToken] JWT 令牌已过期，subject={}",
                    e.getClaims() != null ? e.getClaims().getSubject() : "unknown");
            throw new BusinessException(ErrorCode.TOKEN_EXPIRED);
        } catch (BusinessException e) {
            throw e;
        } catch (JwtException | IllegalArgumentException e) {
            LOGGER.debug("[JwtTokenProvider#parseToken] JWT 验签或解析失败，reason={}", e.getMessage());
            throw new BusinessException(ErrorCode.TOKEN_INVALID);
        }
    }

    /**
     * 判断 JWT 是否格式合法、签名有效且尚未过期。
     *
     * @param token 原始 JWT 字符串
     * @return 有效返回 {@code true}，否则返回 {@code false}
     */
    public boolean validateToken(String token) {
        try {
            parseToken(token);
            return true;
        } catch (BusinessException e) {
            return false;
        }
    }

    /**
     * 核验解析后的 JWT 主体与数据库实时账号记录是否仍然一致有效。
     * <p>
     * 账号被删除、被禁用（{@code status != 1}）或 {@code user.auth_version} 已递增时一律返回 {@code false}，
     * 确保管理员禁用/重新启用账号后旧令牌永久失效。
     *
     * @param principal   已验签的 JWT 主体
     * @param currentUser 数据库实时查询的用户实体
     * @return 有效返回 {@code true}，否则返回 {@code false}
     */
    public boolean matchesUserAuthVersion(JwtPrincipal principal, User currentUser) {
        if (principal == null || currentUser == null) {
            return false;
        }
        if (!Integer.valueOf(1).equals(currentUser.getStatus())) {
            return false;
        }
        if (!Objects.equals(principal.getUserId(), currentUser.getId())) {
            return false;
        }
        return principal.matchesAuthVersion(currentUser.getAuthVersion());
    }

    /**
     * 计算 JWT 令牌的剩余有效时间，用于注销时写入带精确 TTL 的黑名单。
     *
     * @param token 原始 JWT 字符串
     * @return 剩余有效时间；无效或已过期时返回 {@link Duration#ZERO}
     */
    public Duration getRemainingTtl(String token) {
        try {
            return getRemainingTtl(parseToken(token));
        } catch (BusinessException e) {
            return Duration.ZERO;
        }
    }

    /**
     * 基于已解析的 {@link JwtPrincipal} 计算剩余有效时间。
     *
     * @param principal 已解析主体
     * @return 剩余有效时间；不大于 0 时返回 {@link Duration#ZERO}
     */
    public Duration getRemainingTtl(JwtPrincipal principal) {
        if (principal == null || principal.getExpiresAt() == null) {
            return Duration.ZERO;
        }
        Duration remaining = Duration.between(clock.instant(), principal.getExpiresAt());
        return remaining.isNegative() ? Duration.ZERO : remaining;
    }

    /**
     * 从 HTTP 请求的 {@code Authorization} 请求头提取 Bearer 令牌。
     *
     * @param request HTTP 请求
     * @return 原始 JWT 字符串；未携带或非 Bearer 格式返回 {@code null}
     */
    public String resolveBearerToken(HttpServletRequest request) {
        if (request == null) {
            return null;
        }
        return resolveBearerToken(request.getHeader(HttpHeaders.AUTHORIZATION));
    }

    /**
     * 从 {@code Authorization} 头值提取 Bearer 令牌。
     *
     * @param authorizationHeader Authorization 请求头值
     * @return 原始 JWT 字符串；格式不符或为空返回 {@code null}
     */
    public String resolveBearerToken(String authorizationHeader) {
        if (authorizationHeader == null || authorizationHeader.length() <= BEARER_PREFIX.length()) {
            return null;
        }
        if (!authorizationHeader.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            return null;
        }
        String token = authorizationHeader.substring(BEARER_PREFIX.length()).trim();
        return token.isEmpty() ? null : token;
    }

    /**
     * 获取配置的默认令牌有效期（秒）。
     *
     * @return 有效期秒数
     */
    public long getExpireSeconds() {
        return expireSeconds;
    }

    private static Integer extractPositiveInt(Object raw) {
        if (!(raw instanceof Number)) {
            return null;
        }
        long value = ((Number) raw).longValue();
        if (value <= 0 || value > Integer.MAX_VALUE) {
            return null;
        }
        return (int) value;
    }

    private static Integer extractIntOrDefault(Object raw, int defaultValue) {
        if (raw == null) {
            return defaultValue;
        }
        if (!(raw instanceof Number)) {
            return null;
        }
        long value = ((Number) raw).longValue();
        if (value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
            return null;
        }
        return (int) value;
    }

    private static Long extractLong(Object raw) {
        if (!(raw instanceof Number)) {
            return null;
        }
        return ((Number) raw).longValue();
    }

    private static Integer parsePositiveInt(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            int value = Integer.parseInt(text.trim());
            return value > 0 ? value : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
