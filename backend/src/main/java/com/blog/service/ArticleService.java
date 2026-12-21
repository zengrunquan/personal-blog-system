package com.blog.service;

import com.blog.entity.Article;
import com.github.pagehelper.PageInfo;

import java.util.List;

/**
 * 文章服务接口。
 * <p>
 * 支撑文章发布/更新/删除/批删（返回真实删除行数，10.16）、同事务媒体引用同步（10.12/10.13）、
 * 组合条件动态筛选与白名单列排序（10.20）及 PageHelper 分页。
 */
public interface ArticleService {

    /**
     * 发布文章并在同一声明式事务内同步媒体引用。
     *
     * @param article 文章对象
     * @return 参数校验失败消息，成功返回 {@code null}
     */
    String publish(Article article);

    /**
     * 根据 ID 查询文章详情（含关联作者、分类与评论数）。
     *
     * @param id 文章 ID
     * @return 文章对象，不存在返回 {@code null}
     */
    Article findById(Integer id);

    /**
     * 按可见性规则查询文章详情：已发布文章对所有人可见；草稿仅对作者本人或管理员可见。
     *
     * @param id           文章 ID
     * @param viewerUserId 当前访问者 ID（访客为 {@code null}）
     * @param isAdmin      当前访问者是否为管理员
     * @return 对当前访问者可见的文章对象，不可见或不存在统一返回 {@code null}
     */
    Article findVisibleById(Integer id, Integer viewerUserId, boolean isAdmin);

    /**
     * 更新文章并在同一声明式事务内同步媒体引用。
     *
     * @param article 文章对象
     * @return 参数校验失败消息，成功返回 {@code null}
     */
    String update(Article article);

    /**
     * 在同一声明式事务内删除文章及其关联评论和媒体引用。
     *
     * @param articleId 文章 ID
     * @return 是否删除成功
     */
    boolean delete(Integer articleId);

    /**
     * 多表关联动态组合条件查询与白名单列排序分页（修复 10.20）。
     *
     * @param status     文章状态（0-草稿，1-已发布），为空表示不限状态
     * @param categoryId 分类 ID，为空表示不限分类
     * @param userId     作者用户 ID，为空表示不限作者
     * @param keyword    标题/摘要模糊搜索关键词，可为空
     * @param sortBy     排序列白名单键，可为空
     * @param sortOrder  排序方向（asc/desc），可为空
     * @param page       页码（1–100000）
     * @param pageSize   每页条数（1–100）
     * @return PageHelper 分页结果
     */
    PageInfo<Article> findPageByCondition(
            Integer status,
            Integer categoryId,
            Integer userId,
            String keyword,
            String sortBy,
            String sortOrder,
            int page,
            int pageSize
    );

    /**
     * 公开已发布文章组合条件分页查询（固定 {@code status = 1}，支持分类与关键词同时生效及排序）。
     *
     * @param categoryId 分类 ID，可为空
     * @param keyword    搜索关键词，可为空
     * @param sortBy     排序列白名单键，可为空
     * @param sortOrder  排序方向，可为空
     * @param page       页码
     * @param pageSize   每页条数
     * @return PageHelper 分页结果
     */
    PageInfo<Article> findPublishedPage(
            Integer categoryId,
            String keyword,
            String sortBy,
            String sortOrder,
            int page,
            int pageSize
    );

    /**
     * 分页查询已发布文章。
     *
     * @param page     当前页码
     * @param pageSize 每页数量
     * @return 文章列表
     */
    List<Article> findPublished(int page, int pageSize);

    /**
     * 获取已发布文章总数。
     *
     * @return 已发布文章总数
     */
    int getPublishedTotalCount();

    /**
     * 按分类分页查询已发布文章。
     *
     * @param categoryId 分类 ID
     * @param page       当前页码
     * @param pageSize   每页数量
     * @return 文章列表
     */
    List<Article> findByCategory(Integer categoryId, int page, int pageSize);

    /**
     * 获取分类下的已发布文章总数。
     *
     * @param categoryId 分类 ID
     * @return 文章总数
     */
    int getCountByCategory(Integer categoryId);

    /**
     * 按关键词分页搜索已发布文章。
     *
     * @param keyword  关键词
     * @param page     当前页码
     * @param pageSize 每页数量
     * @return 文章列表
     */
    List<Article> search(String keyword, int page, int pageSize);

    /**
     * 获取关键词搜索命中的已发布文章总数。
     *
     * @param keyword 关键词
     * @return 文章总数
     */
    int getSearchTotalCount(String keyword);

    /**
     * 分页查询指定用户的全部文章（含草稿与已发布）。
     *
     * @param userId   用户 ID
     * @param page     当前页码
     * @param pageSize 每页数量
     * @return 文章列表
     */
    List<Article> findByUserId(Integer userId, int page, int pageSize);

    /**
     * 获取指定用户的文章总数。
     *
     * @param userId 用户 ID
     * @return 文章总数
     */
    int getCountByUserId(Integer userId);

    /**
     * 原子递增文章浏览次数。
     *
     * @param articleId 文章 ID
     */
    void incrementViewCount(Integer articleId);

    /**
     * 分页查询全部文章（管理员功能）。
     *
     * @param page     当前页码
     * @param pageSize 每页数量
     * @return 文章列表
     */
    List<Article> findAll(int page, int pageSize);

    /**
     * 获取全部文章总数。
     *
     * @return 文章总数
     */
    int getAllTotalCount();

    /**
     * 批量删除文章并返回**真实从文章表删除的行数**（修复 10.16）。
     * <p>
     * 严格校验入参非空且全部为正整数，自动去重，不将评论或媒体引用删除行数计入结果。
     *
     * @param ids 待删除文章 ID 列表
     * @return 真实删除的文章行数
     */
    int batchDelete(List<Integer> ids);

    /**
     * 批量删除文章（数组重载，委托至 {@link #batchDelete(List)}）。
     *
     * @param ids 待删除文章 ID 数组
     * @return 真实删除的文章行数
     */
    int batchDelete(Integer[] ids);

    /**
     * 获取全部文章（供管理后台 CSV / Excel 导出使用）。
     *
     * @return 全部文章列表
     */
    List<Article> findAll();
}
