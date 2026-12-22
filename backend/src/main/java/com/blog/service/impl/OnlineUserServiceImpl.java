package com.blog.service.impl;

import com.blog.service.CacheKeys;
import com.blog.service.OnlineUserService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 基于滑动活跃窗口的在线用户统计实现（Redis ZSet 优先，无 Redis 自动降级本地内存）。
 * <p>
 * 登录及每次通过 JWT 核验的受保护请求都会刷新用户活跃时间戳；主动注销、禁用或删除账号时立即剔除；
 * Redis 故障时进入冷却期降级到本地内存，绝不阻塞主业务请求。
 */
@Service
public class OnlineUserServiceImpl implements OnlineUserService {

    private static final Logger LOGGER = LoggerFactory.getLogger(OnlineUserServiceImpl.class);
    private static final int MAX_LOCAL_USERS = 4096;
    private static final int MAX_PENDING_OFFLINE = 512;

    private final StringRedisTemplate redisTemplate;
    private final Clock clock;
    private final long activeWindowMillis;
    private final long cooldownMillis;
    private final ConcurrentHashMap<Integer, Long> localActiveUsers = new ConcurrentHashMap<>();
    private final Set<Integer> pendingRedisRemovals = ConcurrentHashMap.newKeySet();
    private final AtomicLong redisUnavailableUntilMillis = new AtomicLong(0L);

    @Autowired
    public OnlineUserServiceImpl(
            @Nullable StringRedisTemplate redisTemplate,
            Clock clock,
            @Value("${blog.online.active-window-minutes:30}") long activeWindowMinutes,
            @Value("${blog.redis.fallback-cooldown-seconds:30}") long cooldownSeconds
    ) {
        this.redisTemplate = redisTemplate;
        this.clock = Objects.requireNonNull(clock, "clock 不能为空");
        this.activeWindowMillis = Math.max(1L, activeWindowMinutes) * 60_000L;
        this.cooldownMillis = Math.max(1L, cooldownSeconds) * 1000L;
    }

    @Override
    public void markOnline(Integer userId) {
        if (userId == null || userId <= 0) {
            return;
        }
        long now = clock.millis();
        recordLocalOnline(userId, now);
        pendingRedisRemovals.remove(userId);

        if (canTryRedis()) {
            try {
                flushPendingRemovals();
                redisTemplate.opsForZSet().add(CacheKeys.ONLINE_USERS_KEY, String.valueOf(userId), now);
                redisTemplate.expire(CacheKeys.ONLINE_USERS_KEY, Duration.ofMillis(activeWindowMillis * 2L));
                markRedisHealthy();
            } catch (RuntimeException e) {
                markRedisUnavailable("markOnline", e);
            }
        }
    }

    @Override
    public void markOffline(Integer userId) {
        if (userId == null || userId <= 0) {
            return;
        }
        localActiveUsers.remove(userId);

        if (canTryRedis()) {
            try {
                redisTemplate.opsForZSet().remove(CacheKeys.ONLINE_USERS_KEY, String.valueOf(userId));
                pendingRedisRemovals.remove(userId);
                markRedisHealthy();
                return;
            } catch (RuntimeException e) {
                markRedisUnavailable("markOffline", e);
            }
        }
        if (redisTemplate != null) {
            recordPendingRemoval(userId);
        }
    }

    @Override
    public int countOnlineUsers() {
        long cutoff = clock.millis() - activeWindowMillis;
        localActiveUsers.entrySet().removeIf(entry -> entry.getValue() < cutoff);

        if (canTryRedis()) {
            try {
                flushPendingRemovals();
                redisTemplate.opsForZSet().removeRangeByScore(
                        CacheKeys.ONLINE_USERS_KEY,
                        Double.NEGATIVE_INFINITY,
                        cutoff - 1L
                );
                Long count = redisTemplate.opsForZSet().zCard(CacheKeys.ONLINE_USERS_KEY);
                markRedisHealthy();
                return count == null ? 0 : (int) Math.min(Math.max(count, 0L), Integer.MAX_VALUE);
            } catch (RuntimeException e) {
                markRedisUnavailable("countOnlineUsers", e);
            }
        }
        return localActiveUsers.size();
    }

    @Override
    public boolean isRedisDegraded() {
        return redisTemplate == null || clock.millis() < redisUnavailableUntilMillis.get();
    }

    private void recordLocalOnline(Integer userId, long now) {
        if (localActiveUsers.size() >= MAX_LOCAL_USERS) {
            long cutoff = now - activeWindowMillis;
            localActiveUsers.entrySet().removeIf(entry -> entry.getValue() < cutoff);
        }
        localActiveUsers.put(userId, now);
    }

    private void recordPendingRemoval(Integer userId) {
        if (pendingRedisRemovals.size() >= MAX_PENDING_OFFLINE) {
            pendingRedisRemovals.clear();
        }
        pendingRedisRemovals.add(userId);
    }

    private void flushPendingRemovals() {
        if (pendingRedisRemovals.isEmpty()) {
            return;
        }
        List<Integer> snapshot = new ArrayList<>(pendingRedisRemovals);
        Object[] members = snapshot.stream().map(String::valueOf).toArray();
        if (members.length > 0) {
            redisTemplate.opsForZSet().remove(CacheKeys.ONLINE_USERS_KEY, members);
        }
        snapshot.forEach(pendingRedisRemovals::remove);
    }

    private boolean canTryRedis() {
        return redisTemplate != null && clock.millis() >= redisUnavailableUntilMillis.get();
    }

    private void markRedisHealthy() {
        long previous = redisUnavailableUntilMillis.getAndSet(0L);
        if (previous > 0L) {
            LOGGER.info("[OnlineUserServiceImpl] Redis 连接已恢复，在线人数统计切回 Redis 模式");
        }
    }

    private void markRedisUnavailable(String operation, RuntimeException error) {
        long now = clock.millis();
        long previous = redisUnavailableUntilMillis.getAndSet(now + cooldownMillis);
        if (previous < now) {
            LOGGER.warn(
                    "[OnlineUserServiceImpl#{}] Redis 不可用，在线人数统计已降级为本地内存模式（冷却 {} 秒），reason={}",
                    operation,
                    cooldownMillis / 1000L,
                    error.getMessage()
            );
        }
    }
}
