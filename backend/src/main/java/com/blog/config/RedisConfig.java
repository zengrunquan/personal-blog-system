package com.blog.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.GenericJackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.StringRedisSerializer;

/**
 * Redis 模板与序列化配置。
 * <p>
 * 仅在存在 {@link RedisConnectionFactory} 时装配 {@link RedisTemplate}，
 * 配合 {@link com.blog.service.impl.CacheServiceImpl} 与 {@link com.blog.service.impl.TokenBlacklistServiceImpl}
 * 的熔断降级机制，在无独立 Redis 服务环境下仍可零报错启动并自动回退至本地内存存储。
 */
@Configuration
public class RedisConfig {

    /**
     * 配置键为字符串、值为 JSON 的通用 {@link RedisTemplate}。
     *
     * @param connectionFactory Redis 连接工厂
     * @return 配置完成的 {@link RedisTemplate}
     */
    @Bean
    @ConditionalOnBean(RedisConnectionFactory.class)
    public RedisTemplate<String, Object> redisTemplate(RedisConnectionFactory connectionFactory) {
        RedisTemplate<String, Object> template = new RedisTemplate<>();
        template.setConnectionFactory(connectionFactory);
        StringRedisSerializer stringSerializer = new StringRedisSerializer();
        GenericJackson2JsonRedisSerializer jsonSerializer = new GenericJackson2JsonRedisSerializer();
        template.setKeySerializer(stringSerializer);
        template.setHashKeySerializer(stringSerializer);
        template.setValueSerializer(jsonSerializer);
        template.setHashValueSerializer(jsonSerializer);
        template.afterPropertiesSet();
        return template;
    }
}
