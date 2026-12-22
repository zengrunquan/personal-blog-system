package com.blog.service;

import com.blog.entity.Category;
import com.blog.service.impl.CacheServiceImpl;
import com.blog.service.impl.OnlineUserServiceImpl;
import com.blog.service.impl.TokenBlacklistServiceImpl;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.ZSetOperations;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Redis 热点缓存与 JWT 黑名单服务测试：验证正常 Redis 读写、无 Redis 自动降级、冷却期免阻塞与恢复。
 */
class RedisDegradedCacheAndBlacklistTest {

    @Test
    void cacheServiceShouldOperateWithoutErrorsWhenRedisTemplateIsAbsent() {
        AdjustableClock clock = new AdjustableClock(Instant.parse("2026-12-21T00:00:00Z"));
        CacheService cacheService = new CacheServiceImpl(null, new ObjectMapper(), clock, 30);
        assertTrue(cacheService.isRedisDegraded());

        Category cat = new Category("Java", "后端");
        cat.setId(1);
        cacheService.set(CacheKeys.CATEGORIES_PUBLIC_COUNTS, List.of(cat), Duration.ofMinutes(5));

        Optional<List<Category>> hit = cacheService.get(
                CacheKeys.CATEGORIES_PUBLIC_COUNTS,
                new TypeReference<List<Category>>() {}
        );
        assertTrue(hit.isPresent());
        assertEquals("Java", hit.get().get(0).getName());

        // 超过 TTL 后自动失效
        clock.advanceSeconds(301);
        assertTrue(cacheService.get(CacheKeys.CATEGORIES_PUBLIC_COUNTS, new TypeReference<List<Category>>() {}).isEmpty());
    }

    @Test
    @SuppressWarnings("unchecked")
    void cacheServiceShouldDegradeOnRedisFailureRespectCooldownAndRecoverAutomatically() {
        AdjustableClock clock = new AdjustableClock(Instant.parse("2026-12-21T00:00:00Z"));
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        doThrow(new RedisConnectionFailureException("Unable to connect to localhost:6379"))
                .when(valueOps).set(anyString(), anyString(), any(Duration.class));

        CacheService cacheService = new CacheServiceImpl(redisTemplate, new ObjectMapper(), clock, 30);

        // 1. 首次写入触发 Redis 异常 -> 自动降级到本地缓存且不抛异常
        cacheService.set("blog:test:key", "hello", Duration.ofMinutes(5));
        assertTrue(cacheService.isRedisDegraded());
        assertEquals(Optional.of("hello"), cacheService.get("blog:test:key", String.class));

        // 2. 冷却期内再次读写不会重复触发 Redis 连接超时（opsForValue 仍仅调用 1 次）
        cacheService.set("blog:test:key2", "world", Duration.ofMinutes(5));
        assertEquals(Optional.of("world"), cacheService.get("blog:test:key2", String.class));
        verify(valueOps, times(1)).set(anyString(), anyString(), any(Duration.class));

        // 3. 冷却期满后 Redis 恢复 -> 自动探测成功并切回 Redis 模式，且未命中时不再跌落读陈旧 localCache
        cacheService.deleteByPrefix(CacheKeys.CATEGORY_PREFIX);
        clock.advanceSeconds(31);
        when(valueOps.get("blog:test:redis")).thenReturn("\"from-redis\"");
        when(valueOps.get("blog:test:key")).thenReturn(null);
        assertEquals(Optional.of("from-redis"), cacheService.get("blog:test:redis", String.class));
        assertFalse(cacheService.isRedisDegraded());
        assertTrue(cacheService.get("blog:test:key", String.class).isEmpty(),
                "Redis 恢复且未命中时不得回退读取旧 localCache");
        verify(redisTemplate, times(1)).delete(List.of(
                CacheKeys.CATEGORIES_ALL,
                CacheKeys.CATEGORIES_PUBLIC_COUNTS,
                CacheKeys.CATEGORIES_ADMIN_COUNTS
        ));
    }

    @Test
    @SuppressWarnings("unchecked")
    void onlineUserServiceShouldTrackActiveWindowAndDegradeCleanlyWithoutRedis() {
        AdjustableClock clock = new AdjustableClock(Instant.parse("2026-12-21T00:00:00Z"));
        OnlineUserService localService = new OnlineUserServiceImpl(null, clock, 30, 30);
        assertTrue(localService.isRedisDegraded());
        assertEquals(0, localService.countOnlineUsers());

        localService.markOnline(1);
        localService.markOnline(2);
        localService.markOnline(1); // 去重
        assertEquals(2, localService.countOnlineUsers());

        // 注销或禁用后立即从在线人数移除
        localService.markOffline(2);
        assertEquals(1, localService.countOnlineUsers());

        // 超过 30 分钟活跃窗口后自动过期归零
        clock.advanceSeconds(31 * 60L);
        assertEquals(0, localService.countOnlineUsers());

        // Redis 可用时通过 ZSet 统计并自动剔除过期成员
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        ZSetOperations<String, String> zSetOps = mock(ZSetOperations.class);
        when(redisTemplate.opsForZSet()).thenReturn(zSetOps);
        when(zSetOps.zCard(CacheKeys.ONLINE_USERS_KEY)).thenReturn(3L);

        OnlineUserService redisService = new OnlineUserServiceImpl(redisTemplate, clock, 30, 30);
        redisService.markOnline(7);
        assertEquals(3, redisService.countOnlineUsers());
        verify(zSetOps).add(eq(CacheKeys.ONLINE_USERS_KEY), eq("7"), any(Double.class));
        redisService.markOffline(7);
        verify(zSetOps).remove(CacheKeys.ONLINE_USERS_KEY, "7");
    }

    @Test
    @SuppressWarnings("unchecked")
    void tokenBlacklistShouldHashTokenUseRedisWhenAvailableAndDegradeCleanlyWhenUnavailable() {
        AdjustableClock clock = new AdjustableClock(Instant.parse("2026-12-21T00:00:00Z"));
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);

        TokenBlacklistService service = new TokenBlacklistServiceImpl(redisTemplate, clock, 30);
        String rawJwt = "header.payload.signature-secret";
        service.blacklist(rawJwt, Duration.ofMinutes(10));

        // 验证存入 Redis 的键使用前缀 + SHA-256 摘要，不暴露原始 JWT
        ArgumentCaptor<String> keyCaptor = ArgumentCaptor.forClass(String.class);
        verify(valueOps).set(keyCaptor.capture(), eq("1"), eq(Duration.ofMinutes(10)));
        assertTrue(keyCaptor.getValue().startsWith(CacheKeys.TOKEN_BLACKLIST_PREFIX));
        assertFalse(keyCaptor.getValue().contains(rawJwt));
        assertTrue(service.isBlacklisted(rawJwt));

        // 模拟 Redis 宕机后黑名单降级仍生效且到期自动清理
        StringRedisTemplate brokenRedis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> brokenOps = mock(ValueOperations.class);
        when(brokenRedis.opsForValue()).thenReturn(brokenOps);
        doThrow(new RedisConnectionFailureException("connection refused"))
                .when(brokenOps).set(anyString(), anyString(), any(Duration.class));
        when(brokenRedis.hasKey(anyString()))
                .thenThrow(new RedisConnectionFailureException("connection refused"));

        TokenBlacklistService degradedService = new TokenBlacklistServiceImpl(brokenRedis, clock, 30);
        degradedService.blacklist("offline.jwt.token", Duration.ofSeconds(60));
        assertTrue(degradedService.isRedisDegraded());
        assertTrue(degradedService.isBlacklisted("offline.jwt.token"));
        assertFalse(degradedService.isBlacklisted("another.valid.token"));

        clock.advanceSeconds(61);
        assertFalse(degradedService.isBlacklisted("offline.jwt.token"));
    }

    private static final class AdjustableClock extends Clock {
        private final AtomicReference<Instant> current;

        private AdjustableClock(Instant initial) {
            this.current = new AtomicReference<>(initial);
        }

        private void advanceSeconds(long seconds) {
            current.updateAndGet(now -> now.plusSeconds(seconds));
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current.get();
        }
    }
}
