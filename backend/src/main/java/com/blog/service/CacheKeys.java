package com.blog.service;

/**
 * 热点数据与安全状态缓存键常量定义。
 */
public final class CacheKeys {

    /** 分类相关缓存前缀（用于写操作后批量失效） */
    public static final String CATEGORY_PREFIX = "blog:categories:";

    /** 全部分类基础列表缓存键 */
    public static final String CATEGORIES_ALL = CATEGORY_PREFIX + "all";

    /** 公开页面分类列表（仅统计已发布文章数，对应 10.19） */
    public static final String CATEGORIES_PUBLIC_COUNTS = CATEGORY_PREFIX + "public:counts";

    /** 管理后台分类列表（统计全量文章数，对应 10.19） */
    public static final String CATEGORIES_ADMIN_COUNTS = CATEGORY_PREFIX + "admin:counts";

    /** JWT 注销黑名单键前缀 */
    public static final String TOKEN_BLACKLIST_PREFIX = "blog:jwt:blacklist:";

    /** 活跃在线用户滑动窗口 ZSet 键 */
    public static final String ONLINE_USERS_KEY = "blog:online:users";

    private CacheKeys() {
    }
}
