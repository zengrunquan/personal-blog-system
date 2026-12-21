package com.blog.security;

import java.time.Instant;
import java.util.Objects;

/**
 * 解析并验签后的 JWT 身份载荷（不可变值对象）。
 * <p>
 * 仅保存认证定位与实时撤权所需的最小声明集合（用户 ID、用户名、角色、认证版本与过期时间）；
 * 受保护接口仍需结合数据库实时账号状态与 {@code auth_version} 核验权限。
 */
public final class JwtPrincipal {

    private final Integer userId;
    private final String username;
    private final Integer role;
    private final Long authVersion;
    private final String tokenId;
    private final Instant issuedAt;
    private final Instant expiresAt;

    /**
     * 构造解析后的 JWT 主体对象。
     *
     * @param userId      用户 ID
     * @param username    用户名
     * @param role        角色（0-普通用户，1-管理员）
     * @param authVersion 令牌签发时的账号认证版本
     * @param tokenId     令牌唯一标识（jti）
     * @param issuedAt    签发时间
     * @param expiresAt   过期时间
     */
    public JwtPrincipal(
            Integer userId,
            String username,
            Integer role,
            Long authVersion,
            String tokenId,
            Instant issuedAt,
            Instant expiresAt
    ) {
        this.userId = Objects.requireNonNull(userId, "userId 不能为空");
        this.username = Objects.requireNonNull(username, "username 不能为空");
        this.role = role != null ? role : 0;
        this.authVersion = Objects.requireNonNull(authVersion, "authVersion 不能为空");
        this.tokenId = tokenId;
        this.issuedAt = Objects.requireNonNull(issuedAt, "issuedAt 不能为空");
        this.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt 不能为空");
    }

    public Integer getUserId() {
        return userId;
    }

    public String getUsername() {
        return username;
    }

    public Integer getRole() {
        return role;
    }

    public Long getAuthVersion() {
        return authVersion;
    }

    public String getTokenId() {
        return tokenId;
    }

    public Instant getIssuedAt() {
        return issuedAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    /**
     * 校验令牌中的认证版本是否与数据库当前认证版本一致。
     *
     * @param currentAuthVersion 数据库实时查询的 {@code user.auth_version}
     * @return 一致返回 {@code true}，为空或不匹配返回 {@code false}
     */
    public boolean matchesAuthVersion(Long currentAuthVersion) {
        return currentAuthVersion != null && authVersion.equals(currentAuthVersion);
    }
}
