package com.blog.vo;

import java.util.List;

/**
 * 管理后台仪表盘聚合视图对象。
 */
public class AdminDashboardVo {

    private final AdminStatsVo stats;
    private final List<ArticleVo> recentArticles;

    public AdminDashboardVo(AdminStatsVo stats, List<ArticleVo> recentArticles) {
        this.stats = stats;
        this.recentArticles = recentArticles;
    }

    public AdminStatsVo getStats() {
        return stats;
    }

    public List<ArticleVo> getRecentArticles() {
        return recentArticles;
    }

    /**
     * 管理后台核心数据统计。
     */
    public static class AdminStatsVo {

        private final int users;
        private final int articles;
        private final int categories;
        private final int online;

        public AdminStatsVo(int users, int articles, int categories, int online) {
            this.users = users;
            this.articles = articles;
            this.categories = categories;
            this.online = online;
        }

        public int getUsers() {
            return users;
        }

        public int getArticles() {
            return articles;
        }

        public int getCategories() {
            return categories;
        }

        public int getOnline() {
            return online;
        }
    }
}
