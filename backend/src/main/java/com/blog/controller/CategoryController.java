package com.blog.controller;

import com.blog.api.response.ApiResponse;
import com.blog.common.ErrorCode;
import com.blog.entity.Category;
import com.blog.exception.BusinessException;
import com.blog.service.CategoryService;
import com.blog.vo.CategoryVo;
import com.blog.vo.VoMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.validation.constraints.Positive;
import java.util.List;
import java.util.Objects;

/**
 * 公开分类只读控制器。
 * <p>
 * 面向公开阅读端返回分类列表与详情，统计口径严格仅计入 {@code status = 1} 已发布文章（修复 10.19），
 * 与管理后台全量统计口径清晰隔离。
 */
@RestController
@RequestMapping("/api/categories")
@Validated
@Tag(name = "公开分类接口", description = "公开分类列表（仅统计已发布文章）与分类详情查询")
public class CategoryController {

    private final CategoryService categoryService;

    @Autowired
    public CategoryController(CategoryService categoryService) {
        this.categoryService = Objects.requireNonNull(categoryService, "categoryService 不能为空");
    }

    /**
     * 获取全部分类及各自已发布文章统计数（走热点缓存）。
     *
     * @return 公开分类列表
     */
    @GetMapping
    @Operation(summary = "获取公开分类列表及已发布文章数")
    public ApiResponse<List<CategoryVo>> list() {
        List<Category> categories = categoryService.findAllWithPublishedArticleCount();
        return ApiResponse.success(VoMapper.toCategoryVos(categories));
    }

    /**
     * 按主键查询单个分类信息。
     *
     * @param id 分类 ID
     * @return 分类详情视图对象
     */
    @GetMapping("/{id}")
    @Operation(summary = "按 ID 查询分类详情")
    public ApiResponse<CategoryVo> detail(
            @PathVariable @Positive(message = "id 必须是正整数") Integer id
    ) {
        List<Category> publicCategories = categoryService.findAllWithPublishedArticleCount();
        if (publicCategories != null) {
            for (Category item : publicCategories) {
                if (item != null && id.equals(item.getId())) {
                    return ApiResponse.success(VoMapper.toCategoryVo(item));
                }
            }
        }
        Category category = categoryService.findById(id);
        if (category == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "分类不存在");
        }
        return ApiResponse.success(VoMapper.toCategoryVo(category));
    }
}
