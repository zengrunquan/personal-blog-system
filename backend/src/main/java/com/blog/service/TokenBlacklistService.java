package com.blog.service;

import java.time.Duration;

/**
 * JWT 令牌注销黑名单服务接口。
 * <p>
 * 注销登录时将令牌（或其唯一标识）写入带剩余有效期的黑名单；
 * 优先写入 Redis 支撑多实例共享，无 Redis 环境下自动降级为本地内存 TTL 黑名单。
 */
public interface TokenBlacklistService {

    /**
     * 将令牌加入注销黑名单，直到其自然过期。
     *
     * @param token 原始 JWT 或令牌唯一标识
     * @param ttl   令牌剩余存活时间（不大于 0 时忽略）
     */
    void blacklist(String token, Duration ttl);

    /**
     * 检查令牌是否已被注销加入黑名单。
     *
     * @param token 原始 JWT 或令牌唯一标识
     * @return 已注销返回 {@code true}，否则返回 {@code false}
     */
    boolean isBlacklisted(String token);

    /**
     * 返回当前是否处于无 Redis 降级冷却期。
     *
     * @return 降级中返回 {@code true}
     */
    boolean isRedisDegraded();
}
