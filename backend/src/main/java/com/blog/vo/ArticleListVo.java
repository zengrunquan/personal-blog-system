package com.blog.vo;

import com.blog.api.response.PageResult;

import java.util.List;

/**
 * 公开文章列表与公开分类统计聚合视图对象。
 */
public class ArticleListVo {

    private final PageResult<ArticleVo> articles;
    private final List<CategoryVo> categories;

    public ArticleListVo(PageResult<ArticleVo> articles, List<CategoryVo> categories) {
        this.articles = articles;
        this.categories = categories;
    }

    public PageResult<ArticleVo> getArticles() {
        return articles;
    }

    public List<CategoryVo> getCategories() {
        return categories;
    }
}
