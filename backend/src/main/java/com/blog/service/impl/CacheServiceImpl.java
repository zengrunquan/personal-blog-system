package com.blog.service.impl;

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
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 基于 Redis 的热点数据缓存实现，内置无 Redis 环境自动降级与熔断冷却恢复机制。
 * <p>
 * 当 Redis 不可用时，首次失败记录警告日志并进入可配置冷却期（默认 30 秒），
 * 期间直接读写本地 TTL 内存缓存，避免每次请求承受连接超时与异常堆栈刷屏；
 * 冷却期满后自动探测 Redis 恢复。
 */
@Service
public class CacheServiceImpl implements CacheService {

    private static final Logger LOGGER = LoggerFactory.getLogger(CacheServiceImpl.class);
    private static final int MAX_LOCAL_ENTRIES = 512;

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final long cooldownMillis;
    private final ConcurrentHashMap<String, LocalCacheEntry> localCache = new ConcurrentHashMap<>();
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
                redisTemplate.opsForValue().set(key, json, ttl);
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
                markRedisHealthy();
            } catch (RuntimeException e) {
                markRedisUnavailable("delete", key, e);
            }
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
                Set<String> keys = redisTemplate.keys(prefix + "*");
                if (keys != null && !keys.isEmpty()) {
                    redisTemplate.delete(keys);
                }
                markRedisHealthy();
            } catch (RuntimeException e) {
                markRedisUnavailable("deleteByPrefix", prefix, e);
            }
        }
    }

    @Override
    public boolean isRedisDegraded() {
        return redisTemplate == null || clock.millis() < redisUnavailableUntilMillis.get();
    }

    private String readRaw(String key) {
        if (canTryRedis()) {
            try {
                String value = redisTemplate.opsForValue().get(key);
                markRedisHealthy();
                if (value != null) {
                    return value;
                }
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
            LOGGER.info("[CacheServiceImpl] Redis 连接已恢复，缓存服务切回 Redis 模式");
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
