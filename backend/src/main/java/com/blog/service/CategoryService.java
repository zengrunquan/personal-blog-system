package com.blog.service;

import com.blog.entity.Category;
import com.github.pagehelper.PageInfo;

import java.util.List;

/**
 * 分类服务接口。
 * <p>
 * 明确区分公开页面已发布文章统计口径与管理后台全量文章统计口径（修复 10.19），
 * 并对热点分类查询接入支持无 Redis 自动降级的缓存与写后失效。
 */
public interface CategoryService {

    /**
     * 新增分类（默认排序权重为 0）。
     *
     * @param name        分类名称
     * @param description 分类描述
     * @return 失败消息，成功返回 {@code null}
     */
    String add(String name, String description);

    /**
     * 新增分类（带排序顺序）。
     *
     * @param name        分类名称
     * @param description 分类描述
     * @param sortOrder   排序权重
     * @return 失败消息，成功返回 {@code null}
     */
    String add(String name, String description, int sortOrder);

    /**
     * 根据主键 ID 查询分类。
     *
     * @param id 分类 ID
     * @return 分类对象，不存在返回 {@code null}
     */
    Category findById(Integer id);

    /**
     * 获取全部分类列表（走热点缓存）。
     *
     * @return 分类列表
     */
    List<Category> findAll();

    /**
     * 使用 PageHelper 分页查询分类列表。
     *
     * @param page     页码
     * @param pageSize 每页条数
     * @return PageHelper 分页结果
     */
    PageInfo<Category> findPage(int page, int pageSize);

    /**
     * 获取分类列表（分页）。
     *
     * @param page     当前页码
     * @param pageSize 每页数量
     * @return 分类列表
     */
    List<Category> findByPage(int page, int pageSize);

    /**
     * 获取分类总数。
     *
     * @return 分类总数
     */
    int getTotalCount();

    /**
     * 更新分类名称、描述与排序权重。
     *
     * @param category 分类对象
     * @return 失败消息，成功返回 {@code null}
     */
    String update(Category category);

    /**
     * 在声明式事务内级联删除分类及其下文章、评论与媒体引用。
     *
     * @param categoryId 分类 ID
     * @return 是否删除成功
     */
    boolean delete(Integer categoryId);

    /**
     * 获取公开页面分类列表（仅统计 {@code status = 1} 已发布文章数，修复 10.19，走热点缓存）。
     *
     * @return 带公开已发布文章数的分类列表
     */
    List<Category> findAllWithPublishedArticleCount();

    /**
     * 获取管理后台分类列表（统计含草稿在内的全量文章数，修复 10.19，走热点缓存）。
     *
     * @return 带全量文章数的分类列表
     */
    List<Category> findAllWithAllArticleCount();

    /**
     * 兼容方法：返回公开口径的分类及已发布文章统计数（委托至 {@link #findAllWithPublishedArticleCount()}）。
     *
     * @return 分类列表
     */
    List<Category> findAllWithArticleCount();
}
