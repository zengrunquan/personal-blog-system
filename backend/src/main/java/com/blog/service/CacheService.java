package com.blog.service;

import com.fasterxml.jackson.core.type.TypeReference;

import java.time.Duration;
import java.util.Optional;

/**
 * 热点数据缓存服务接口。
 * <p>
 * 优先使用 Redis 存储热点数据；当运行环境无 Redis 或连接异常时自动降级为进程内 TTL 缓存，
 * 保障应用启动与业务请求零报错。
 */
public interface CacheService {

    /**
     * 按键读取缓存并反序列化为目标类型。
     *
     * @param key  缓存键
     * @param type 目标类型
     * @param <T>  返回值泛型
     * @return 命中时返回反序列化对象，未命中或失效时返回 {@link Optional#empty()}
     */
    <T> Optional<T> get(String key, Class<T> type);

    /**
     * 按键读取缓存并反序列化为泛型集合或复杂对象。
     *
     * @param key           缓存键
     * @param typeReference Jackson 泛型类型引用
     * @param <T>           返回值泛型
     * @return 命中时返回反序列化对象，未命中或失效时返回 {@link Optional#empty()}
     */
    <T> Optional<T> get(String key, TypeReference<T> typeReference);

    /**
     * 写入带过期时间的缓存项。
     *
     * @param key   缓存键
     * @param value 缓存值（将被 JSON 序列化）
     * @param ttl   存活时间（必须大于 0）
     */
    void set(String key, Object value, Duration ttl);

    /**
     * 删除指定缓存键。
     *
     * @param key 缓存键
     */
    void delete(String key);

    /**
     * 按前缀批量清除关联缓存键（如分类变更后清理公开与后台两套分类统计缓存）。
     *
     * @param prefix 键前缀
     */
    void deleteByPrefix(String prefix);

    /**
     * 返回当前是否处于无 Redis 降级冷却期。
     *
     * @return 若近期 Redis 不可用已切换本地回退返回 {@code true}
     */
    boolean isRedisDegraded();
}
