package com.blog.service;

import com.blog.config.MediaConfig;
import com.blog.config.RedisConfig;
import com.blog.config.SecurityCryptoConfig;
import com.blog.mapper.ArticleMapper;
import com.blog.mapper.CategoryMapper;
import com.blog.mapper.CommentMapper;
import com.blog.mapper.MediaMapper;
import com.blog.mapper.UserMapper;
import com.blog.media.maintenance.MediaBackfillService;
import com.blog.media.maintenance.MediaBackfillTransactionService;
import com.blog.media.service.AttachmentDownloadNameService;
import com.blog.media.service.MediaCleanupConfig;
import com.blog.media.service.MediaCleanupService;
import com.blog.media.service.MediaCleanupTransactionService;
import com.blog.media.service.MediaReferenceService;
import com.blog.media.service.MediaUploadService;
import com.blog.media.service.MediaUploadTransactionService;
import com.blog.media.storage.MediaFileStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * Spring 容器全量装配冒烟测试：
 * 验证阶段 3 全部业务 Service、媒体 Service、配置类与定时/事务代理在无 Redis 环境下可零报错装配启动。
 */
class Stage3SpringContextWiringTest {

    @Test
    void allStage3ServicesAndConfigsShouldWireCleanlyWithoutRedis() {
        try (AnnotationConfigApplicationContext context =
                     new AnnotationConfigApplicationContext(Stage3WiringTestConfig.class)) {
            assertNotNull(context.getBean(UserService.class));
            assertNotNull(context.getBean(ArticleService.class));
            assertNotNull(context.getBean(ArticleExportService.class));
            assertNotNull(context.getBean(CategoryService.class));
            assertNotNull(context.getBean(CommentService.class));
            assertNotNull(context.getBean(CacheService.class));
            assertNotNull(context.getBean(TokenBlacklistService.class));
            assertNotNull(context.getBean(OnlineUserService.class));
            assertNotNull(context.getBean(AttachmentDownloadNameService.class));
            assertNotNull(context.getBean(MediaReferenceService.class));
            assertNotNull(context.getBean(MediaUploadService.class));
            assertNotNull(context.getBean(MediaUploadTransactionService.class));
            assertNotNull(context.getBean(MediaCleanupService.class));
            assertNotNull(context.getBean(MediaCleanupTransactionService.class));
            assertNotNull(context.getBean(MediaBackfillService.class));
            assertNotNull(context.getBean(MediaBackfillTransactionService.class));
            assertNotNull(context.getBean(MediaFileStore.class));
            assertNotNull(context.getBean(BCryptPasswordEncoder.class));

            MediaCleanupConfig cleanupConfig = context.getBean(MediaCleanupConfig.class);
            assertFalse(cleanupConfig.isEnabled(), "SpringBoot 环境下默认必须关闭后台媒体清理器");

            CacheService cacheService = context.getBean(CacheService.class);
            assertTrue(cacheService.isRedisDegraded(), "无 Redis Bean 时缓存必须自动处于本地降级状态");

            TokenBlacklistService blacklistService = context.getBean(TokenBlacklistService.class);
            assertTrue(blacklistService.isRedisDegraded(), "无 Redis Bean 时黑名单必须自动处于本地降级状态");
        }
    }

    @TestConfiguration
    @EnableTransactionManagement
    @EnableScheduling
    @Import({SecurityCryptoConfig.class, MediaConfig.class, RedisConfig.class})
    @ComponentScan(basePackages = {
            "com.blog.service.impl",
            "com.blog.media.service",
            "com.blog.media.maintenance"
    })
    static class Stage3WiringTestConfig {

        @Bean
        UserMapper userMapper() {
            return mock(UserMapper.class);
        }

        @Bean
        ArticleMapper articleMapper() {
            return mock(ArticleMapper.class);
        }

        @Bean
        CategoryMapper categoryMapper() {
            return mock(CategoryMapper.class);
        }

        @Bean
        CommentMapper commentMapper() {
            return mock(CommentMapper.class);
        }

        @Bean
        MediaMapper mediaMapper() {
            return mock(MediaMapper.class);
        }

        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper();
        }

        @Bean
        PlatformTransactionManager transactionManager() {
            return new AbstractPlatformTransactionManager() {
                @Override
                protected Object doGetTransaction() {
                    return new Object();
                }

                @Override
                protected void doBegin(Object transaction, TransactionDefinition definition) {
                }

                @Override
                protected void doCommit(DefaultTransactionStatus status) {
                }

                @Override
                protected void doRollback(DefaultTransactionStatus status) {
                }
            };
        }
    }
}
