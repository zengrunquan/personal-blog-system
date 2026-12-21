package com.blog.vo;

import java.util.List;

/**
 * 公开首页聚合视图对象。
 */
public class HomeVo {

    private final List<ArticleVo> featuredArticles;
    private final List<CategoryVo> categories;
    private final HomeStatsVo stats;

    public HomeVo(List<ArticleVo> featuredArticles, List<CategoryVo> categories, HomeStatsVo stats) {
        this.featuredArticles = featuredArticles;
        this.categories = categories;
        this.stats = stats;
    }

    public List<ArticleVo> getFeaturedArticles() {
        return featuredArticles;
    }

    public List<CategoryVo> getCategories() {
        return categories;
    }

    public HomeStatsVo getStats() {
        return stats;
    }

    /**
     * 首页站点统计概览。
     */
    public static class HomeStatsVo {

        private final int articles;
        private final int categories;
        private final int authors;

        public HomeStatsVo(int articles, int categories, int authors) {
            this.articles = articles;
            this.categories = categories;
            this.authors = authors;
        }

        public int getArticles() {
            return articles;
        }

        public int getCategories() {
            return categories;
        }

        public int getAuthors() {
            return authors;
        }
    }
}
