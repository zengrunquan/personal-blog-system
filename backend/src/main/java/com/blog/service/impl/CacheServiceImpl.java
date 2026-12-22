package com.blog.service.impl;

import com.blog.service.CacheKeys;
import com.blog.service.CacheService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 基于 Redis 的热点数据缓存实现，内置无 Redis 环境自动降级与熔断冷却恢复机制。
 * <p>
 * 当 Redis 不可用时，首次失败记录警告日志并进入可配置冷却期（默认 30 秒），
 * 期间读写本地 TTL 内存缓存并登记待补删的 Redis 键/前缀；
 * 冷却期满恢复 Redis 后先补发失效删除并清空降级本地缓存，避免双向陈旧脏读。
 */
@Service
public class CacheServiceImpl implements CacheService {

    private static final Logger LOGGER = LoggerFactory.getLogger(CacheServiceImpl.class);
    private static final int MAX_LOCAL_ENTRIES = 512;
    private static final int MAX_PENDING_EVICTIONS = 256;
    private static final List<String> KNOWN_CATEGORY_KEYS = List.of(
            CacheKeys.CATEGORIES_ALL,
            CacheKeys.CATEGORIES_PUBLIC_COUNTS,
            CacheKeys.CATEGORIES_ADMIN_COUNTS
    );

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final long cooldownMillis;
    private final ConcurrentHashMap<String, LocalCacheEntry> localCache = new ConcurrentHashMap<>();
    private final Set<String> pendingRedisKeyEvictions = ConcurrentHashMap.newKeySet();
    private final Set<String> pendingRedisPrefixEvictions = ConcurrentHashMap.newKeySet();
    private final AtomicLong redisUnavailableUntilMillis = new AtomicLong(0L);

    @Autowired
    public CacheServiceImpl(
            @Nullable StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            Clock clock,
            @Value("${blog.redis.fallback-cooldown-seconds:30}") long cooldownSeconds
    ) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper 不能为空");
        this.clock = Objects.requireNonNull(clock, "clock 不能为空");
        this.cooldownMillis = Math.max(1L, cooldownSeconds) * 1000L;
    }

    @Override
    public <T> Optional<T> get(String key, Class<T> type) {
        if (key == null || key.isBlank() || type == null) {
            return Optional.empty();
        }
        String raw = readRaw(key);
        if (raw == null) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(objectMapper.readValue(raw, type));
        } catch (JsonProcessingException e) {
            LOGGER.warn("[CacheServiceImpl#get] 缓存反序列化失败，已淘汰脏键 key={}", key, e);
            delete(key);
            return Optional.empty();
        }
    }

    @Override
    public <T> Optional<T> get(String key, TypeReference<T> typeReference) {
        if (key == null || key.isBlank() || typeReference == null) {
            return Optional.empty();
        }
        String raw = readRaw(key);
        if (raw == null) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(objectMapper.readValue(raw, typeReference));
        } catch (JsonProcessingException e) {
            LOGGER.warn("[CacheServiceImpl#get] 泛型缓存反序列化失败，已淘汰脏键 key={}", key, e);
            delete(key);
            return Optional.empty();
        }
    }

    @Override
    public void set(String key, Object value, Duration ttl) {
        if (key == null || key.isBlank() || value == null || ttl == null || ttl.isNegative() || ttl.isZero()) {
            return;
        }
        String json;
        try {
            json = objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            LOGGER.warn("[CacheServiceImpl#set] 缓存值序列化失败，跳过写入 key={}", key, e);
            return;
        }

        if (canTryRedis()) {
            try {
                flushPendingRedisEvictions();
                redisTemplate.opsForValue().set(key, json, ttl);
                pendingRedisKeyEvictions.remove(key);
                markRedisHealthy();
                localCache.remove(key);
                return;
            } catch (RuntimeException e) {
                markRedisUnavailable("set", key, e);
            }
        }
        putLocal(key, json, ttl);
    }

    @Override
    public void delete(String key) {
        if (key == null || key.isBlank()) {
            return;
        }
        localCache.remove(key);
        if (canTryRedis()) {
            try {
                redisTemplate.delete(key);
                pendingRedisKeyEvictions.remove(key);
                markRedisHealthy();
                return;
            } catch (RuntimeException e) {
                markRedisUnavailable("delete", key, e);
            }
        }
        if (redisTemplate != null) {
            recordPendingKeyEviction(key);
        }
    }

    @Override
    public void deleteByPrefix(String prefix) {
        if (prefix == null || prefix.isBlank()) {
            return;
        }
        localCache.keySet().removeIf(k -> k.startsWith(prefix));
        if (canTryRedis()) {
            try {
                evictRedisByPrefix(prefix);
                pendingRedisPrefixEvictions.remove(prefix);
                markRedisHealthy();
                return;
            } catch (RuntimeException e) {
                markRedisUnavailable("deleteByPrefix", prefix, e);
            }
        }
        if (redisTemplate != null) {
            recordPendingPrefixEviction(prefix);
        }
    }

    @Override
    public boolean isRedisDegraded() {
        return redisTemplate == null || clock.millis() < redisUnavailableUntilMillis.get();
    }

    private String readRaw(String key) {
        if (canTryRedis()) {
            try {
                // 冷却恢复切回 Redis 前先补删降级期间产生的失效键，防止读回陈旧 Redis 缓存。
                flushPendingRedisEvictions();
                String value = redisTemplate.opsForValue().get(key);
                markRedisHealthy();
                // Redis 健康时以 Redis 为权威结果（未命中直接返回 null），不得跌落读陈旧 localCache。
                return value;
            } catch (RuntimeException e) {
                markRedisUnavailable("get", key, e);
            }
        }
        LocalCacheEntry entry = localCache.get(key);
        if (entry == null) {
            return null;
        }
        if (clock.millis() >= entry.expiresAtMillis) {
            localCache.remove(key, entry);
            return null;
        }
        return entry.payload;
    }

    private void evictRedisByPrefix(String prefix) {
        if (CacheKeys.CATEGORY_PREFIX.equals(prefix)) {
            redisTemplate.delete(KNOWN_CATEGORY_KEYS);
            return;
        }
        Set<String> keys = redisTemplate.keys(prefix + "*");
        if (keys != null && !keys.isEmpty()) {
            redisTemplate.delete(keys);
        }
    }

    private void flushPendingRedisEvictions() {
        if (!pendingRedisPrefixEvictions.isEmpty()) {
            List<String> prefixes = new ArrayList<>(pendingRedisPrefixEvictions);
            for (String prefix : prefixes) {
                evictRedisByPrefix(prefix);
                pendingRedisPrefixEvictions.remove(prefix);
            }
        }
        if (!pendingRedisKeyEvictions.isEmpty()) {
            List<String> keys = new ArrayList<>(pendingRedisKeyEvictions);
            redisTemplate.delete(keys);
            keys.forEach(pendingRedisKeyEvictions::remove);
        }
    }

    private void recordPendingKeyEviction(String key) {
        if (pendingRedisKeyEvictions.size() >= MAX_PENDING_EVICTIONS) {
            pendingRedisKeyEvictions.clear();
        }
        pendingRedisKeyEvictions.add(key);
    }

    private void recordPendingPrefixEviction(String prefix) {
        if (pendingRedisPrefixEvictions.size() >= MAX_PENDING_EVICTIONS) {
            pendingRedisPrefixEvictions.clear();
        }
        pendingRedisPrefixEvictions.add(prefix);
    }

    private void putLocal(String key, String payload, Duration ttl) {
        long now = clock.millis();
        if (localCache.size() >= MAX_LOCAL_ENTRIES) {
            localCache.entrySet().removeIf(e -> now >= e.getValue().expiresAtMillis);
            if (localCache.size() >= MAX_LOCAL_ENTRIES) {
                localCache.clear();
            }
        }
        localCache.put(key, new LocalCacheEntry(payload, now + ttl.toMillis()));
    }

    private boolean canTryRedis() {
        return redisTemplate != null && clock.millis() >= redisUnavailableUntilMillis.get();
    }

    private void markRedisHealthy() {
        long previous = redisUnavailableUntilMillis.getAndSet(0L);
        if (previous > 0L) {
            localCache.clear();
            LOGGER.info("[CacheServiceImpl] Redis 连接已恢复，缓存服务切回 Redis 模式并已清理降级本地缓存");
        }
    }

    private void markRedisUnavailable(String operation, String key, RuntimeException error) {
        long now = clock.millis();
        long until = now + cooldownMillis;
        long previous = redisUnavailableUntilMillis.getAndSet(until);
        if (previous < now) {
            LOGGER.warn(
                    "[CacheServiceImpl#{}] Redis 不可用，已自动降级为本地内存缓存（冷却 {} 秒），key={}，reason={}",
                    operation,
                    cooldownMillis / 1000L,
                    key,
                    error.getMessage()
            );
        }
    }

    private static final class LocalCacheEntry {
        private final String payload;
        private final long expiresAtMillis;

        private LocalCacheEntry(String payload, long expiresAtMillis) {
            this.payload = payload;
            this.expiresAtMillis = expiresAtMillis;
        }
    }
}
