package com.blog.service;

/**
 * 活跃在线用户统计服务接口。
 * <p>
 * 基于滑动活跃时间窗口统计去重在线用户数，供管理后台仪表盘展示；
 * 优先使用 Redis ZSet 持久化活跃时间戳，无 Redis 环境自动平滑降级为本地内存统计。
 */
public interface OnlineUserService {

    /**
     * 登记或续期指定用户的在线活跃状态。
     *
     * @param userId 用户 ID
     */
    void markOnline(Integer userId);

    /**
     * 立即移除指定用户的在线状态（用于主动注销、账号禁用或账号删除）。
     *
     * @param userId 用户 ID
     */
    void markOffline(Integer userId);

    /**
     * 统计当前活跃窗口内的去重在线用户总数。
     *
     * @return 活跃在线用户数（非负整数）
     */
    int countOnlineUsers();

    /**
     * 返回当前是否处于无 Redis 或 Redis 冷却期的本地内存降级状态。
     *
     * @return 降级返回 {@code true}
     */
    boolean isRedisDegraded();
}
