package com.blog.service.impl;

import com.blog.api.exception.ApiException;
import com.blog.entity.Article;
import com.blog.entity.Comment;
import com.blog.mapper.ArticleMapper;
import com.blog.mapper.CommentMapper;
import com.blog.service.CommentService;
import com.blog.util.HtmlEscapeUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.servlet.http.HttpServletResponse;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * 评论服务实现类。
 */
@Service
public class CommentServiceImpl implements CommentService {

    private final CommentMapper commentMapper;
    private final ArticleMapper articleMapper;

    @Autowired
    public CommentServiceImpl(CommentMapper commentMapper, ArticleMapper articleMapper) {
        this.commentMapper = Objects.requireNonNull(commentMapper, "commentMapper 不能为空");
        this.articleMapper = Objects.requireNonNull(articleMapper, "articleMapper 不能为空");
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public String addComment(String content, Integer userId, Integer articleId) {
        return addComment(content, userId, false, articleId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public String addComment(String content, Integer userId, boolean isAdmin, Integer articleId) {
        if (userId == null) {
            return "用户未登录";
        }
        if (articleId == null || articleId <= 0) {
            throw new ApiException(HttpServletResponse.SC_NOT_FOUND, "NOT_FOUND", "文章不存在");
        }

        // 先核验目标文章存在性与可见性，确保未授权用户对他人草稿与不存在 ID 收到完全一致的 404（修复 10.14）。
        Article article = articleMapper.selectById(articleId);
        if (article == null) {
            throw new ApiException(HttpServletResponse.SC_NOT_FOUND, "NOT_FOUND", "文章不存在");
        }
        if (!Integer.valueOf(1).equals(article.getStatus())) {
            boolean canSeeDraft = isAdmin || Objects.equals(userId, article.getUserId());
            if (!canSeeDraft) {
                throw new ApiException(HttpServletResponse.SC_NOT_FOUND, "NOT_FOUND", "文章不存在");
            }
            throw new ApiException(
                    HttpServletResponse.SC_BAD_REQUEST,
                    "DRAFT_COMMENT_FORBIDDEN",
                    "草稿文章禁止发表评论"
            );
        }

        if (content == null || content.trim().isEmpty()) {
            return "评论内容不能为空";
        }
        String trimmed = content.trim();
        if (trimmed.length() > 1000) {
            return "评论内容不能超过1000个字符";
        }

        String safeContent = HtmlEscapeUtil.escapePlainText(trimmed);
        Comment comment = new Comment(safeContent, userId, articleId);
        int inserted = commentMapper.insert(comment);
        return inserted > 0 ? null : "发表评论失败";
    }

    @Override
    public List<Comment> findByArticleId(Integer articleId) {
        if (articleId == null || articleId <= 0) {
            return Collections.emptyList();
        }
        return commentMapper.selectByArticleId(articleId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean delete(Integer commentId, Integer userId, boolean isAdmin) {
        if (commentId == null || userId == null) {
            return false;
        }
        Comment comment = commentMapper.selectById(commentId);
        if (comment == null) {
            return false;
        }
        if (!isAdmin && !Objects.equals(comment.getUserId(), userId)) {
            return false;
        }
        return commentMapper.deleteById(commentId) > 0;
    }
}
