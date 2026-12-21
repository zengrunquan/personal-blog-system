package com.blog.mapper;

import com.blog.entity.Article;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 文章表 MyBatis 数据访问接口。
 * <p>
 * 支撑文章+用户+分类+评论数多表关联查询、动态组合条件筛选（状态/分类/作者/关键词同时生效）、
 * 白名单列升序/降序切换，以及返回真实受影响行数的批量删除。
 */
@Mapper
public interface ArticleMapper {

    /**
     * 新增文章并回填自增主键 ID。
     *
     * @param article 文章实体
     * @return 受影响行数
     */
    int insert(Article article);

    /**
     * 根据主键 ID 多表关联查询文章详情（包含作者信息、分类名称与评论数）。
     *
     * @param id 文章 ID
     * @return 文章实体，不存在时返回 {@code null}
     */
    Article selectById(@Param("id") Integer id);

    /**
     * 更新文章标题、正文、摘要、封面、分类与发布状态。
     *
     * @param article 包含 ID 与待更新字段的文章实体
     * @return 受影响行数
     */
    int update(Article article);

    /**
     * 根据主键 ID 删除单篇文章。
     *
     * @param id 文章 ID
     * @return 实际删除的文章行数（0 或 1）
     */
    int deleteById(@Param("id") Integer id);

    /**
     * 按 ID 列表批量删除文章并返回真实删除的 {@code article} 行数。
     * <p>
     * 调用方应先对入参执行非空、正整数校验与去重；当列表为空时安全返回 0 且不误删数据。
     *
     * @param ids 待删除的文章 ID 列表
     * @return 实际从文章表删除的行数
     */
    int deleteByIds(@Param("ids") List<Integer> ids);

    /**
     * 删除指定分类下的全部文章（供分类删除声明式事务调用）。
     *
     * @param categoryId 分类 ID
     * @return 实际删除的文章行数
     */
    int deleteByCategoryId(@Param("categoryId") Integer categoryId);

    /**
     * 多表关联动态组合条件查询文章列表，并按白名单字段排序（配合 PageHelper 完成分页）。
     * <p>
     * {@code status}、{@code categoryId}、{@code userId}、{@code keyword} 可任意组合生效，
     * 彻底解决历史关键词搜索与分类筛选互斥的问题。
     *
     * @param status     文章状态（0-草稿，1-已发布），为空表示不限状态
     * @param categoryId 分类 ID，为空表示不限分类
     * @param userId     作者用户 ID，为空表示不限作者
     * @param keyword    标题/摘要模糊搜索关键词，为空或纯空白表示不限关键词
     * @param sortBy     排序列白名单键（id/title/viewCount/status/createTime/updateTime/commentCount），可为空
     * @param sortOrder  排序方向（asc/desc，默认 desc），可为空
     * @return 满足条件的文章列表（含关联作者、分类和评论数）
     */
    List<Article> selectByCondition(
            @Param("status") Integer status,
            @Param("categoryId") Integer categoryId,
            @Param("userId") Integer userId,
            @Param("keyword") String keyword,
            @Param("sortBy") String sortBy,
            @Param("sortOrder") String sortOrder
    );

    /**
     * 按与 {@link #selectByCondition} 完全一致的动态条件统计文章总数，确保列表与总数同口径。
     *
     * @param status     文章状态，为空表示不限状态
     * @param categoryId 分类 ID，为空表示不限分类
     * @param userId     作者用户 ID，为空表示不限作者
     * @param keyword    模糊搜索关键词，为空或纯空白表示不限关键词
     * @return 满足条件的文章总数
     */
    int countByCondition(
            @Param("status") Integer status,
            @Param("categoryId") Integer categoryId,
            @Param("userId") Integer userId,
            @Param("keyword") String keyword
    );

    /**
     * 原子递增指定文章的浏览次数。
     *
     * @param id 文章 ID
     * @return 受影响行数
     */
    int incrementViewCount(@Param("id") Integer id);

    /**
     * 查询全部文章及关联信息，按创建时间倒序排列，供管理后台 CSV/Excel 导出使用。
     *
     * @return 全部文章列表
     */
    List<Article> selectAllForExport();

    /**
     * 读取历史媒体回填所需的文章 ID、正文与封面图列。
     *
     * @return 仅包含回填必需字段的文章列表
     */
    List<Article> selectAllForBackfill();
}
