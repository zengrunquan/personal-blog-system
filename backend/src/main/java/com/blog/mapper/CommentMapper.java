package com.blog.mapper;

import com.blog.entity.Comment;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 评论表 MyBatis 数据访问接口。
 * <p>
 * 支撑评论发表、关联用户信息的评论列表查询以及单篇/批量/按分类的评论清理。
 */
@Mapper
public interface CommentMapper {

    /**
     * 新增评论并回填自增主键 ID。
     *
     * @param comment 评论实体
     * @return 受影响行数
     */
    int insert(Comment comment);

    /**
     * 根据主键 ID 查询评论及其评论者信息。
     *
     * @param id 评论 ID
     * @return 评论实体，不存在时返回 {@code null}
     */
    Comment selectById(@Param("id") Integer id);

    /**
     * 查询指定文章下的全部评论（关联用户名、昵称与头像，按发布时间正序）。
     *
     * @param articleId 文章 ID
     * @return 评论列表
     */
    List<Comment> selectByArticleId(@Param("articleId") Integer articleId);

    /**
     * 查询指定用户发表的全部评论（按发布时间倒序）。
     *
     * @param userId 用户 ID
     * @return 评论列表
     */
    List<Comment> selectByUserId(@Param("userId") Integer userId);

    /**
     * 统计指定文章的评论总数。
     *
     * @param articleId 文章 ID
     * @return 评论数
     */
    int countByArticleId(@Param("articleId") Integer articleId);

    /**
     * 根据主键 ID 删除单条评论。
     *
     * @param id 评论 ID
     * @return 实际删除行数
     */
    int deleteById(@Param("id") Integer id);

    /**
     * 删除指定文章下的全部评论。
     *
     * @param articleId 文章 ID
     * @return 实际删除的评论行数
     */
    int deleteByArticleId(@Param("articleId") Integer articleId);

    /**
     * 批量删除多篇文章关联的全部评论（与文章批量删除分离计数，避免污染文章删除数）。
     *
     * @param articleIds 文章 ID 列表
     * @return 实际删除的评论行数
     */
    int deleteByArticleIds(@Param("articleIds") List<Integer> articleIds);

    /**
     * 删除指定分类下全部文章关联的评论（供分类删除事务调用）。
     *
     * @param categoryId 分类 ID
     * @return 实际删除的评论行数
     */
    int deleteByCategoryId(@Param("categoryId") Integer categoryId);
}
