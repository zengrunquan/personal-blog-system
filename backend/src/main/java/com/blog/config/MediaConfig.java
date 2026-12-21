package com.blog.config;

import com.blog.media.service.MediaCleanupConfig;
import com.blog.media.storage.LocalMediaFileStore;
import com.blog.media.storage.MediaFileStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.nio.file.Path;
import java.time.Clock;

/**
 * 媒体存储、时钟与后台清理参数 Spring 配置。
 * <p>
 * 默认关闭后台媒体清理器（{@code blog.media.cleanup-enabled=false}），避免未验收或本地开发时误删上传文件；
 * 上传根目录严格遵守 {@code blog.upload.dir} 优先于 {@code BLOG_UPLOAD_DIR} 优先于源码目录 {@code docs/uploads}。
 */
@Configuration
public class MediaConfig {

    /**
     * 注册系统 UTC 时钟 Bean，便于业务服务与单测注入确定性时间。
     *
     * @return UTC 时钟
     */
    @Bean
    public Clock systemClock() {
        return Clock.systemUTC();
    }

    /**
     * 注册本地媒体文件存储 Bean。
     *
     * @param configuredUploadDir 外部配置的上传根目录（为空时延迟按源码根目录解析）
     * @return 媒体文件存储实现
     */
    @Bean
    public MediaFileStore mediaFileStore(@Value("${blog.upload.dir:}") String configuredUploadDir) {
        if (configuredUploadDir != null && !configuredUploadDir.trim().isEmpty()) {
            return new LocalMediaFileStore(Path.of(configuredUploadDir.trim()));
        }
        return new LocalMediaFileStore();
    }

    /**
     * 从 Spring 配置装配并严格校验媒体清理器参数，默认关闭自动清理。
     *
     * @param enabled             是否启用后台媒体清理
     * @param retentionHours      无引用或临时媒体缓冲保留小时数
     * @param intervalMinutes     清理轮询间隔分钟数
     * @param batchSize           单轮最大清理资产数
     * @param claimTimeoutMinutes 认领超时判定分钟数
     * @return 校验后的不可变清理配置
     */
    @Bean
    public MediaCleanupConfig mediaCleanupConfig(
            @Value("${blog.media.cleanup-enabled:false}") boolean enabled,
            @Value("${blog.media.retention-hours:24}") int retentionHours,
            @Value("${blog.media.interval-minutes:30}") int intervalMinutes,
            @Value("${blog.media.batch-size:20}") int batchSize,
            @Value("${blog.media.claim-timeout-minutes:15}") int claimTimeoutMinutes
    ) {
        return new MediaCleanupConfig(
                enabled,
                retentionHours,
                intervalMinutes,
                batchSize,
                claimTimeoutMinutes
        );
    }
}
