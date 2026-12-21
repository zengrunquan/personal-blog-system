package com.blog.vo;

import java.util.List;

/**
 * 文章详情与评论列表聚合视图对象。
 */
public class ArticleDetailVo {

    private final ArticleVo article;
    private final List<CommentVo> comments;

    public ArticleDetailVo(ArticleVo article, List<CommentVo> comments) {
        this.article = article;
        this.comments = comments;
    }

    public ArticleVo getArticle() {
        return article;
    }

    public List<CommentVo> getComments() {
        return comments;
    }
}
