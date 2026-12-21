package com.blog.mapper;

import com.blog.entity.Category;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 文章分类表 MyBatis 数据访问接口。
 * <p>
 * 明确区分公开页面已发布文章统计口径与管理后台全量文章统计口径，
 * 避免公开分类列表将未发布草稿计入可见文章数。
 */
@Mapper
public interface CategoryMapper {

    /**
     * 新增文章分类并回填自增主键 ID。
     *
     * @param category 分类实体
     * @return 受影响行数
     */
    int insert(Category category);

    /**
     * 根据主键 ID 查询分类。
     *
     * @param id 分类 ID
     * @return 分类实体，不存在时返回 {@code null}
     */
    Category selectById(@Param("id") Integer id);

    /**
     * 根据唯一名称查询分类。
     *
     * @param name 分类名称
     * @return 分类实体，不存在时返回 {@code null}
     */
    Category selectByName(@Param("name") String name);

    /**
     * 统计指定名称的分类数量，用于唯一性检查。
     *
     * @param name 分类名称
     * @return 匹配数量
     */
    int countByName(@Param("name") String name);

    /**
     * 按排序权重升序、创建时间倒序查询全部分类（可配合 PageHelper 分页）。
     *
     * @return 分类列表
     */
    List<Category> selectAll();

    /**
     * 统计分类总数。
     *
     * @return 分类总数
     */
    int countAll();

    /**
     * 更新分类名称、描述与排序权重。
     *
     * @param category 包含 ID 与待更新字段的分类实体
     * @return 受影响行数
     */
    int update(Category category);

    /**
     * 根据主键 ID 删除分类记录。
     *
     * @param id 分类 ID
     * @return 实际删除行数
     */
    int deleteById(@Param("id") Integer id);

    /**
     * 查询全部分类及各分类下**已发布文章**（{@code status = 1}）数量。
     * <p>
     * 供公开首页与公开文章列表使用；使用 {@code LEFT JOIN ... ON ... AND a.status = 1}
     * 保证无已发布文章或仅含草稿的分类仍会返回且计数为 0。
     *
     * @return 带公开文章统计数的分类列表
     */
    List<Category> selectAllWithPublishedArticleCount();

    /**
     * 查询全部分类及各分类下**全部文章**（含草稿与已发布）数量。
     * <p>
     * 供管理员后台分类管理使用，反映真实文章归属规模。
     *
     * @return 带全量文章统计数的分类列表
     */
    List<Category> selectAllWithAllArticleCount();
}
