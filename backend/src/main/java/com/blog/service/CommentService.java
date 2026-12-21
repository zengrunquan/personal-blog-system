package com.blog.service;

import com.blog.entity.Comment;

import java.util.List;

/**
 * 评论服务接口。
 * <p>
 * 强制校验文章存在性与草稿评论禁令（修复 10.14）：他人不可见草稿统一抛出 404，
 * 作者或管理员尝试评论草稿明确拒绝，并对评论纯文本执行 {@code HtmlUtils.htmlEscape}。
 */
public interface CommentService {

    /**
     * 发表评论（普通用户视角，委托至 {@link #addComment(String, Integer, boolean, Integer)}）。
     *
     * @param content   评论内容
     * @param userId    用户 ID
     * @param articleId 文章 ID
     * @return 校验失败消息，成功返回 {@code null}
     */
    String addComment(String content, Integer userId, Integer articleId);

    /**
     * 发表评论并校验目标文章可见性与发布状态（修复 10.14）。
     *
     * @param content   评论内容
     * @param userId    评论用户 ID
     * @param isAdmin   当前用户是否为管理员
     * @param articleId 文章 ID
     * @return 内容校验失败消息，成功返回 {@code null}
     */
    String addComment(String content, Integer userId, boolean isAdmin, Integer articleId);

    /**
     * 查询文章的评论列表（关联评论者昵称、用户名与头像）。
     *
     * @param articleId 文章 ID
     * @return 评论列表
     */
    List<Comment> findByArticleId(Integer articleId);

    /**
     * 删除评论（仅评论作者或管理员有权操作）。
     *
     * @param commentId 评论 ID
     * @param userId    当前用户 ID
     * @param isAdmin   是否为管理员
     * @return 是否删除成功
     */
    boolean delete(Integer commentId, Integer userId, boolean isAdmin);
}
