package com.blog.media.service;

/**
 * 延迟媒体回收服务接口。
 * <p>
 * 默认关闭自动调度，启用后按认领令牌分离数据库状态迁移与物理文件删除，
 * 并保护 {@code LEGACY_PROTECTED}、{@code MISSING_BINARY} 及仍有业务引用的共享文件。
 */
public interface MediaCleanupService {

    /**
     * 执行单轮延迟媒体清理并返回可审计报告。
     *
     * @return 清理执行报告
     */
    CleanupReport runOnce();
}
