package com.blog.controller;

import com.blog.api.response.ApiResponse;
import com.blog.api.response.PageResult;
import com.blog.api.security.CurrentPrincipal;
import com.blog.common.ErrorCode;
import com.blog.dto.ArticleSaveRequest;
import com.blog.entity.Article;
import com.blog.entity.User;
import com.blog.exception.BusinessException;
import com.blog.service.ArticleService;
import com.blog.service.CategoryService;
import com.blog.service.CommentService;
import com.blog.vo.ArticleDetailVo;
import com.blog.vo.ArticleListVo;
import com.blog.vo.ArticleVo;
import com.blog.vo.VoMapper;
import com.github.pagehelper.PageInfo;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;
import javax.validation.Valid;
import javax.validation.constraints.Positive;
import java.util.Map;
import java.util.Objects;

/**
 * 文章公开检索与作者管理 RESTful 控制器。
 * <p>
 * 支持分类与关键词动态组合筛选（10.20）、白名单列排序、PageHelper 分页边界保护（10.15）、
 * 公开分类已发布统计口径（10.19）及草稿可见性防探测控制。
 */
@RestController
@RequestMapping("/api/articles")
@Validated
@Tag(name = "文章接口", description = "公开文章组合筛选/排序分页、文章详情以及登录用户的文章增删改")
public class ArticleController {

    private static final Logger LOGGER = LoggerFactory.getLogger(ArticleController.class);
    private static final int DEFAULT_PAGE = 1;
    private static final int DEFAULT_PAGE_SIZE = 8;

    private final ArticleService articleService;
    private final CategoryService categoryService;
    private final CommentService commentService;

    @Autowired
    public ArticleController(
            ArticleService articleService,
            CategoryService categoryService,
            CommentService commentService
    ) {
        this.articleService = Objects.requireNonNull(articleService, "articleService 不能为空");
        this.categoryService = Objects.requireNonNull(categoryService, "categoryService 不能为空");
        this.commentService = Objects.requireNonNull(commentService, "commentService 不能为空");
    }

    /**
     * 公开已发布文章组合筛选、白名单列排序与 PageHelper 分页查询。
     *
     * @param page       页码（1–100000，默认 1）
     * @param pageNum    页码兼容别名（当 {@code page} 未传时生效）
     * @param pageSize   每页条数（1–100，默认 8）
     * @param q          标题/摘要模糊搜索关键词
     * @param keyword    搜索关键词兼容别名（当 {@code q} 未传时生效）
     * @param category   分类 ID
     * @param categoryId 分类 ID 兼容别名（当 {@code category} 未传时生效）
     * @param sortBy     白名单排序列（id/title/viewCount/status/updateTime/commentCount/createTime）
     * @param sortOrder  排序方向（asc/desc）
     * @return 分页文章列表与公开分类统计
     */
    @GetMapping
    @Operation(summary = "组合筛选并分页查询公开已发布文章")
    public ApiResponse<ArticleListVo> list(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer pageNum,
            @RequestParam(defaultValue = "8") int pageSize,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer category,
            @RequestParam(required = false) Integer categoryId,
            @RequestParam(required = false) String sortBy,
            @RequestParam(required = false) String sortOrder
    ) {
        int resolvedPage = page != null ? page : (pageNum != null ? pageNum : DEFAULT_PAGE);
        Integer resolvedCategoryId = category != null ? category : categoryId;
        if (resolvedCategoryId != null && resolvedCategoryId <= 0) {
            throw BusinessException.validation("category", "category 必须是正整数");
        }
        String resolvedKeyword = firstNonBlank(q, keyword);
        String normalizedSortBy = normalizeBlank(sortBy);
        String normalizedSortOrder = normalizeBlank(sortOrder);

        PageInfo<Article> pageInfo = articleService.findPublishedPage(
                resolvedCategoryId,
                resolvedKeyword,
                normalizedSortBy,
                normalizedSortOrder,
                resolvedPage,
                pageSize
        );
        PageResult<ArticleVo> articles = VoMapper.toPageResult(
                pageInfo,
                resolvedPage,
                pageSize,
                VoMapper::toArticleVos
        );
        ArticleListVo vo = new ArticleListVo(
                articles,
                VoMapper.toCategoryVos(categoryService.findAllWithPublishedArticleCount())
        );
        return ApiResponse.success(vo);
    }

    /**
     * 查询文章详情与关联评论；草稿文章仅作者本人或管理员可见，其余访问者统一返回 404。
     *
     * @param id      文章 ID
     * @param request 当前 HTTP 请求
     * @return 文章详情与评论列表
     */
    @GetMapping("/{id}")
    @Operation(summary = "查询文章详情与评论列表")
    public ApiResponse<ArticleDetailVo> detail(
            @PathVariable @Positive(message = "id 必须是正整数") Integer id,
            HttpServletRequest request
    ) {
        User viewer = CurrentPrincipal.optional(request);
        Integer viewerId = viewer == null ? null : viewer.getId();
        boolean isAdmin = viewer != null && viewer.isAdmin();

        Article article = articleService.findVisibleById(id, viewerId, isAdmin);
        if (article == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "文章不存在");
        }
        if (Integer.valueOf(1).equals(article.getStatus())) {
            articleService.incrementViewCount(id);
        }
        ArticleDetailVo vo = new ArticleDetailVo(
                VoMapper.toArticleVo(article),
                VoMapper.toCommentVos(commentService.findByArticleId(id))
        );
        return ApiResponse.success(vo);
    }

    /**
     * 创建并发布/保存草稿文章。
     *
     * @param body    文章创建请求体
     * @param request 当前 HTTP 请求
     * @return 已保存的文章视图对象
     */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "创建新文章或草稿")
    public ApiResponse<ArticleVo> create(
            @Valid @RequestBody ArticleSaveRequest body,
            HttpServletRequest request
    ) {
        User user = CurrentPrincipal.require(request);
        Article article = toArticleEntity(body);
        article.setUserId(user.getId());

        String result = articleService.publish(article);
        if (result != null) {
            throw BusinessException.validation(resolveArticleErrorField(result), result);
        }
        LOGGER.info("[ArticleController#create] 文章创建成功，articleId={}，userId={}",
                article.getId(), user.getId());
        return ApiResponse.success(VoMapper.toArticleVo(article), "文章已保存");
    }

    /**
     * 更新指定文章（仅文章作者本人或管理员有权修改）。
     *
     * @param id      文章 ID
     * @param body    文章更新请求体
     * @param request 当前 HTTP 请求
     * @return 更新后的文章视图对象
     */
    @PutMapping("/{id}")
    @Operation(summary = "更新指定文章")
    public ApiResponse<ArticleVo> update(
            @PathVariable @Positive(message = "id 必须是正整数") Integer id,
            @Valid @RequestBody ArticleSaveRequest body,
            HttpServletRequest request
    ) {
        User user = CurrentPrincipal.require(request);
        Article existing = articleService.findById(id);
        if (existing == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "文章不存在");
        }
        requireArticleOwner(user, existing);

        existing.setTitle(cleanText(body.getTitle()));
        existing.setContent(body.getContent());
        existing.setSummary(cleanText(body.getSummary()));
        existing.setCategoryId(body.getCategoryId());
        existing.setStatus(normalizeStatus(body.getStatus()));
        existing.setCoverImage(cleanText(body.getCoverImage()));

        String result = articleService.update(existing);
        if (result != null) {
            throw BusinessException.validation(resolveArticleErrorField(result), result);
        }
        LOGGER.info("[ArticleController#update] 文章更新成功，articleId={}，operatorId={}", id, user.getId());
        return ApiResponse.success(VoMapper.toArticleVo(existing), "文章已更新");
    }

    /**
     * 删除指定文章（仅文章作者本人或管理员有权删除）。
     *
     * @param id      文章 ID
     * @param request 当前 HTTP 请求
     * @return 被删除的文章 ID
     */
    @DeleteMapping("/{id}")
    @Operation(summary = "删除指定文章")
    public ApiResponse<Map<String, Integer>> delete(
            @PathVariable @Positive(message = "id 必须是正整数") Integer id,
            HttpServletRequest request
    ) {
        User user = CurrentPrincipal.require(request);
        Article existing = articleService.findById(id);
        if (existing == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "文章不存在");
        }
        requireArticleOwner(user, existing);

        if (!articleService.delete(id)) {
            throw new BusinessException(ErrorCode.DELETE_FAILED, "删除文章失败");
        }
        LOGGER.info("[ArticleController#delete] 文章删除成功，articleId={}，operatorId={}", id, user.getId());
        return ApiResponse.success(Map.of("id", id), "文章已删除");
    }

    private static Article toArticleEntity(ArticleSaveRequest body) {
        Article article = new Article();
        article.setTitle(cleanText(body.getTitle()));
        article.setContent(body.getContent());
        article.setSummary(cleanText(body.getSummary()));
        article.setCategoryId(body.getCategoryId());
        article.setStatus(normalizeStatus(body.getStatus()));
        article.setCoverImage(cleanText(body.getCoverImage()));
        return article;
    }

    private static void requireArticleOwner(User user, Article article) {
        if (!user.isAdmin() && !Objects.equals(user.getId(), article.getUserId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "只能操作自己的文章");
        }
    }

    private static int normalizeStatus(Integer status) {
        return status != null && status == 0 ? 0 : 1;
    }

    private static String cleanText(String value) {
        return value == null ? null : value.trim();
    }

    private static String normalizeBlank(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String firstNonBlank(String primary, String fallback) {
        String normalizedPrimary = normalizeBlank(primary);
        return normalizedPrimary != null ? normalizedPrimary : normalizeBlank(fallback);
    }

    private static String resolveArticleErrorField(String message) {
        if (message.contains("标题")) {
            return "title";
        }
        if (message.contains("分类")) {
            return "categoryId";
        }
        if (message.contains("封面")) {
            return "coverImage";
        }
        return "content";
    }
}
