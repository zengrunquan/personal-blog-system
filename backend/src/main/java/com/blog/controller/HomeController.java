package com.blog.controller;

import com.blog.api.response.ApiResponse;
import com.blog.service.ArticleService;
import com.blog.service.CategoryService;
import com.blog.service.UserService;
import com.blog.vo.HomeVo;
import com.blog.vo.VoMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Objects;

/**
 * 公开首页聚合数据控制器。
 * <p>
 * 汇总首页精选已发布文章、公开分类统计（仅含已发布文章，修复 10.19）与站点统计数据。
 */
@RestController
@RequestMapping("/api/home")
@Tag(name = "首页接口", description = "公开首页精选文章、分类统计与站点概览")
public class HomeController {

    private static final int FEATURED_PAGE_SIZE = 6;

    private final ArticleService articleService;
    private final CategoryService categoryService;
    private final UserService userService;

    @Autowired
    public HomeController(
            ArticleService articleService,
            CategoryService categoryService,
            UserService userService
    ) {
        this.articleService = Objects.requireNonNull(articleService, "articleService 不能为空");
        this.categoryService = Objects.requireNonNull(categoryService, "categoryService 不能为空");
        this.userService = Objects.requireNonNull(userService, "userService 不能为空");
    }

    /**
     * 获取首页展示所需的聚合数据。
     *
     * @return 首页精选文章、公开分类统计与站点概览
     */
    @GetMapping
    @Operation(summary = "获取公开首页聚合数据")
    public ApiResponse<HomeVo> home() {
        HomeVo.HomeStatsVo stats = new HomeVo.HomeStatsVo(
                articleService.getPublishedTotalCount(),
                categoryService.getTotalCount(),
                userService.getTotalCount()
        );
        HomeVo vo = new HomeVo(
                VoMapper.toArticleVos(articleService.findPublished(1, FEATURED_PAGE_SIZE)),
                VoMapper.toCategoryVos(categoryService.findAllWithPublishedArticleCount()),
                stats
        );
        return ApiResponse.success(vo);
    }
}
