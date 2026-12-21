package com.blog.service.impl;

import com.blog.service.CacheKeys;
import com.blog.service.TokenBlacklistService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * JWT 黑名单服务实现，支持 Redis 存储与无 Redis 环境自动降级。
 * <p>
 * 令牌先做 SHA-256 摘要再落库/入内存，避免明文凭据滞留缓存键中；
 * 写入黑名单时同时登记本地过期表，确保即便 Redis 突发中断，本实例内已注销的令牌仍立即失效。
 */
@Service
public class TokenBlacklistServiceImpl implements TokenBlacklistService {

    private static final Logger LOGGER = LoggerFactory.getLogger(TokenBlacklistServiceImpl.class);
    private static final int MAX_LOCAL_TOKENS = 4096;

    private final StringRedisTemplate redisTemplate;
    private final Clock clock;
    private final long cooldownMillis;
    private final ConcurrentHashMap<String, Long> localBlacklist = new ConcurrentHashMap<>();
    private final AtomicLong redisUnavailableUntilMillis = new AtomicLong(0L);

    @Autowired
    public TokenBlacklistServiceImpl(
            @Nullable StringRedisTemplate redisTemplate,
            Clock clock,
            @Value("${blog.redis.fallback-cooldown-seconds:30}") long cooldownSeconds
    ) {
        this.redisTemplate = redisTemplate;
        this.clock = Objects.requireNonNull(clock, "clock 不能为空");
        this.cooldownMillis = Math.max(1L, cooldownSeconds) * 1000L;
    }

    @Override
    public void blacklist(String token, Duration ttl) {
        if (token == null || token.isBlank() || ttl == null || ttl.isNegative() || ttl.isZero()) {
            return;
        }
        String key = buildKey(token);
        recordLocal(key, ttl);
        if (canTryRedis()) {
            try {
                redisTemplate.opsForValue().set(key, "1", ttl);
                markRedisHealthy();
            } catch (RuntimeException e) {
                markRedisUnavailable("blacklist", e);
            }
        }
    }

    @Override
    public boolean isBlacklisted(String token) {
        if (token == null || token.isBlank()) {
            return false;
        }
        String key = buildKey(token);
        Long localExpiry = localBlacklist.get(key);
        long now = clock.millis();
        if (localExpiry != null) {
            if (now < localExpiry) {
                return true;
            }
            localBlacklist.remove(key, localExpiry);
        }
        if (canTryRedis()) {
            try {
                Boolean exists = redisTemplate.hasKey(key);
                markRedisHealthy();
                return Boolean.TRUE.equals(exists);
            } catch (RuntimeException e) {
                markRedisUnavailable("isBlacklisted", e);
            }
        }
        return false;
    }

    @Override
    public boolean isRedisDegraded() {
        return redisTemplate == null || clock.millis() < redisUnavailableUntilMillis.get();
    }

    private void recordLocal(String key, Duration ttl) {
        long now = clock.millis();
        if (localBlacklist.size() >= MAX_LOCAL_TOKENS) {
            localBlacklist.entrySet().removeIf(entry -> now >= entry.getValue());
        }
        localBlacklist.put(key, now + ttl.toMillis());
    }

    private boolean canTryRedis() {
        return redisTemplate != null && clock.millis() >= redisUnavailableUntilMillis.get();
    }

    private void markRedisHealthy() {
        long previous = redisUnavailableUntilMillis.getAndSet(0L);
        if (previous > 0L) {
            LOGGER.info("[TokenBlacklistServiceImpl] Redis 连接已恢复，Token 黑名单切回 Redis 模式");
        }
    }

    private void markRedisUnavailable(String operation, RuntimeException error) {
        long now = clock.millis();
        long previous = redisUnavailableUntilMillis.getAndSet(now + cooldownMillis);
        if (previous < now) {
            LOGGER.warn(
                    "[TokenBlacklistServiceImpl#{}] Redis 不可用，Token 黑名单已降级为本地内存模式（冷却 {} 秒），reason={}",
                    operation,
                    cooldownMillis / 1000L,
                    error.getMessage()
            );
        }
    }

    private static String buildKey(String token) {
        return CacheKeys.TOKEN_BLACKLIST_PREFIX + sha256Hex(token.trim());
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                sb.append(Character.forDigit((b >>> 4) & 0x0f, 16));
                sb.append(Character.forDigit(b & 0x0f, 16));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM 缺少 SHA-256 算法", e);
        }
    }
}
