package com.blog.controller;

import com.blog.api.response.ApiResponse;
import com.blog.api.response.PageResult;
import com.blog.api.security.CurrentPrincipal;
import com.blog.common.ErrorCode;
import com.blog.dto.BatchDeleteArticlesRequest;
import com.blog.dto.CategorySaveRequest;
import com.blog.dto.UserStatusUpdateRequest;
import com.blog.entity.Article;
import com.blog.entity.Category;
import com.blog.entity.User;
import com.blog.exception.BusinessException;
import com.blog.service.ArticleExportService;
import com.blog.service.ArticleService;
import com.blog.service.CategoryService;
import com.blog.service.OnlineUserService;
import com.blog.service.UserService;
import com.blog.util.UploadFileDownloadUtil;
import com.blog.vo.AdminDashboardVo;
import com.blog.vo.ArticleVo;
import com.blog.vo.CategoryVo;
import com.blog.vo.UserVo;
import com.blog.vo.VoMapper;
import com.github.pagehelper.PageInfo;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.lang.Nullable;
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
import javax.servlet.http.HttpServletResponse;
import javax.validation.Valid;
import javax.validation.constraints.Positive;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * 管理后台 RESTful 控制器（仅 {@code role = 1} 管理员可访问）。
 * <p>
 * 覆盖后台仪表盘、用户筛选/列排序/状态撤权/删除、文章组合筛选/列排序/单删/真实行数批删（10.16）、
 * 分类全量口径管理（10.19）以及 CSV 单流安全导出（10.8）与 Apache POI Excel（{@code .xlsx}）导出。
 */
@RestController
@RequestMapping("/api/admin")
@Validated
@Tag(name = "后台管理接口", description = "管理员专用的仪表盘、用户管理、文章管理、分类管理与报表导出")
public class AdminController {

    private static final Logger LOGGER = LoggerFactory.getLogger(AdminController.class);
    private static final int DEFAULT_PAGE = 1;
    private static final int DASHBOARD_RECENT_SIZE = 6;
    private static final String CSV_CONTENT_TYPE = "text/csv;charset=UTF-8";
    private static final String EXCEL_CONTENT_TYPE =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private final UserService userService;
    private final ArticleService articleService;
    private final CategoryService categoryService;
    private final ArticleExportService articleExportService;
    private final OnlineUserService onlineUserService;

    @Autowired
    public AdminController(
            UserService userService,
            ArticleService articleService,
            CategoryService categoryService,
            ArticleExportService articleExportService,
            @Nullable OnlineUserService onlineUserService
    ) {
        this.userService = Objects.requireNonNull(userService, "userService 不能为空");
        this.articleService = Objects.requireNonNull(articleService, "articleService 不能为空");
        this.categoryService = Objects.requireNonNull(categoryService, "categoryService 不能为空");
        this.articleExportService = Objects.requireNonNull(
                articleExportService, "articleExportService 不能为空"
        );
        this.onlineUserService = onlineUserService;
    }

    /**
     * 获取管理后台仪表盘核心统计与最新文章摘要。
     *
     * @param request 当前 HTTP 请求
     * @return 后台仪表盘数据
     */
    @GetMapping({"", "/dashboard"})
    @Operation(summary = "获取管理后台仪表盘数据")
    public ApiResponse<AdminDashboardVo> dashboard(HttpServletRequest request) {
        requireAdmin(request);
        int onlineUsers = onlineUserService == null ? 0 : onlineUserService.countOnlineUsers();
        AdminDashboardVo.AdminStatsVo stats = new AdminDashboardVo.AdminStatsVo(
                userService.getTotalCount(),
                articleService.getAllTotalCount(),
                categoryService.getTotalCount(),
                onlineUsers
        );
        AdminDashboardVo vo = new AdminDashboardVo(
                stats,
                VoMapper.toArticleVos(articleService.findAll(1, DASHBOARD_RECENT_SIZE))
        );
        return ApiResponse.success(vo);
    }

    /**
     * 管理后台用户列表动态条件筛选、白名单列排序与 PageHelper 分页查询。
     *
     * @param page      页码（1–100000，默认 1）
     * @param pageNum   页码兼容别名
     * @param pageSize  每页条数（1–100，默认 15）
     * @param q         用户名/昵称/邮箱关键词
     * @param keyword   关键词兼容别名
     * @param role      角色筛选（0-普通用户，1-管理员）
     * @param status    状态筛选（0-禁用，1-启用）
     * @param sortBy    白名单排序列（id/username/nickname/role/status/createTime）
     * @param sortOrder 排序方向（asc/desc）
     * @param request   当前 HTTP 请求
     * @return 脱敏用户分页结果
     */
    @GetMapping("/users")
    @Operation(summary = "分页查询并按列排序管理后台用户列表")
    public ApiResponse<PageResult<UserVo>> listUsers(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer pageNum,
            @RequestParam(defaultValue = "15") int pageSize,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer role,
            @RequestParam(required = false) Integer status,
            @RequestParam(required = false) String sortBy,
            @RequestParam(required = false) String sortOrder,
            HttpServletRequest request
    ) {
        requireAdmin(request);
        int resolvedPage = page != null ? page : (pageNum != null ? pageNum : DEFAULT_PAGE);
        if (role != null && role != 0 && role != 1) {
            throw BusinessException.validation("role", "角色仅支持 0 或 1");
        }
        if (status != null && status != 0 && status != 1) {
            throw BusinessException.validation("status", "状态仅支持 0 或 1");
        }

        PageInfo<User> pageInfo = userService.findPage(
                firstNonBlank(q, keyword),
                role,
                status,
                normalizeBlank(sortBy),
                normalizeBlank(sortOrder),
                resolvedPage,
                pageSize
        );
        return ApiResponse.success(
                VoMapper.toPageResult(pageInfo, resolvedPage, pageSize, VoMapper::toUserVos)
        );
    }

    /**
     * 启用或禁用指定用户（原子递增 {@code auth_version} 实时撤权）。
     *
     * @param id      目标用户 ID
     * @param body    目标状态请求体
     * @param request 当前 HTTP 请求
     * @return 更新后的用户状态
     */
    @PutMapping("/users/{id}/status")
    @Operation(summary = "启用或禁用指定用户")
    public ApiResponse<Map<String, Integer>> updateUserStatus(
            @PathVariable @Positive(message = "id 必须是正整数") Integer id,
            @Valid @RequestBody UserStatusUpdateRequest body,
            HttpServletRequest request
    ) {
        User admin = requireAdmin(request);
        if (Objects.equals(admin.getId(), id) && Integer.valueOf(0).equals(body.getStatus())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "不能禁用当前登录的管理员账号");
        }
        if (!userService.updateStatus(id, body.getStatus())) {
            throw new BusinessException(ErrorCode.UPDATE_FAILED, "状态更新失败");
        }
        if (Integer.valueOf(0).equals(body.getStatus()) && onlineUserService != null) {
            onlineUserService.markOffline(id);
        }
        LOGGER.info("[AdminController#updateUserStatus] 用户状态已更新，targetUserId={}，status={}，adminId={}",
                id, body.getStatus(), admin.getId());
        return ApiResponse.success(Map.of("id", id, "status", body.getStatus()), "用户状态已更新");
    }

    /**
     * 删除指定用户账号（禁止删除当前登录的管理员自身）。
     *
     * @param id      目标用户 ID
     * @param request 当前 HTTP 请求
     * @return 被删除的用户 ID
     */
    @DeleteMapping("/users/{id}")
    @Operation(summary = "删除指定用户")
    public ApiResponse<Map<String, Integer>> deleteUser(
            @PathVariable @Positive(message = "id 必须是正整数") Integer id,
            HttpServletRequest request
    ) {
        User admin = requireAdmin(request);
        if (Objects.equals(admin.getId(), id)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "不能删除当前登录的管理员账号");
        }
        if (!userService.deleteUser(id)) {
            throw new BusinessException(ErrorCode.DELETE_FAILED, "用户删除失败");
        }
        if (onlineUserService != null) {
            onlineUserService.markOffline(id);
        }
        LOGGER.info("[AdminController#deleteUser] 用户已删除，targetUserId={}，adminId={}", id, admin.getId());
        return ApiResponse.success(Map.of("id", id), "删除成功");
    }

    /**
     * 管理后台文章全量动态筛选、白名单列排序与 PageHelper 分页查询。
     *
     * @param page       页码（1–100000，默认 1）
     * @param pageNum    页码兼容别名
     * @param pageSize   每页条数（1–100，默认 15）
     * @param status     状态筛选（0-草稿，1-已发布）
     * @param category   分类 ID 筛选
     * @param categoryId 分类 ID 兼容别名
     * @param userId     作者用户 ID 筛选
     * @param q          标题/摘要模糊搜索关键词
     * @param keyword    关键词兼容别名
     * @param sortBy     白名单排序列
     * @param sortOrder  排序方向（asc/desc）
     * @param request    当前 HTTP 请求
     * @return 文章分页结果
     */
    @GetMapping("/articles")
    @Operation(summary = "分页查询并按列排序管理后台文章列表")
    public ApiResponse<PageResult<ArticleVo>> listArticles(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer pageNum,
            @RequestParam(defaultValue = "15") int pageSize,
            @RequestParam(required = false) Integer status,
            @RequestParam(required = false) Integer category,
            @RequestParam(required = false) Integer categoryId,
            @RequestParam(required = false) Integer userId,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String sortBy,
            @RequestParam(required = false) String sortOrder,
            HttpServletRequest request
    ) {
        requireAdmin(request);
        int resolvedPage = page != null ? page : (pageNum != null ? pageNum : DEFAULT_PAGE);
        if (status != null && status != 0 && status != 1) {
            throw BusinessException.validation("status", "文章状态仅支持 0 或 1");
        }
        Integer resolvedCategoryId = category != null ? category : categoryId;
        if (resolvedCategoryId != null && resolvedCategoryId <= 0) {
            throw BusinessException.validation("category", "category 必须是正整数");
        }
        if (userId != null && userId <= 0) {
            throw BusinessException.validation("userId", "userId 必须是正整数");
        }

        PageInfo<Article> pageInfo = articleService.findPageByCondition(
                status,
                resolvedCategoryId,
                userId,
                firstNonBlank(q, keyword),
                normalizeBlank(sortBy),
                normalizeBlank(sortOrder),
                resolvedPage,
                pageSize
        );
        return ApiResponse.success(
                VoMapper.toPageResult(pageInfo, resolvedPage, pageSize, VoMapper::toArticleVos)
        );
    }

    /**
     * 管理后台删除单篇文章。
     *
     * @param id      文章 ID
     * @param request 当前 HTTP 请求
     * @return 被删除的文章 ID
     */
    @DeleteMapping("/articles/{id}")
    @Operation(summary = "管理后台删除单篇文章")
    public ApiResponse<Map<String, Integer>> deleteArticle(
            @PathVariable @Positive(message = "id 必须是正整数") Integer id,
            HttpServletRequest request
    ) {
        User admin = requireAdmin(request);
        if (!articleService.delete(id)) {
            throw new BusinessException(ErrorCode.DELETE_FAILED, "文章删除失败");
        }
        LOGGER.info("[AdminController#deleteArticle] 后台删除文章成功，articleId={}，adminId={}",
                id, admin.getId());
        return ApiResponse.success(Map.of("id", id), "删除成功");
    }

    /**
     * 管理后台批量删除文章并返回文章表真实删除行数（修复 10.16）。
     *
     * @param body    待删除文章 ID 列表（非空、全正整数、服务层自动去重）
     * @param request 当前 HTTP 请求
     * @return 真实删除的文章行数
     */
    @PostMapping("/articles/batch-delete")
    @Operation(summary = "批量删除文章（返回真实删除行数）")
    public ApiResponse<Map<String, Integer>> batchDeleteArticles(
            @Valid @RequestBody BatchDeleteArticlesRequest body,
            HttpServletRequest request
    ) {
        User admin = requireAdmin(request);
        int deleted = articleService.batchDelete(body.getIds());
        LOGGER.info("[AdminController#batchDeleteArticles] 后台批量删除文章完成，deleted={}，adminId={}",
                deleted, admin.getId());
        return ApiResponse.success(Map.of("deleted", deleted), "文章已批量删除");
    }

    /**
     * 导出管理后台全量文章数据：默认 CSV（修复 10.8 单流与公式防护），传入 {@code format=xlsx} 导出 Excel。
     * <p>
     * 严格遵守“先完成数据库查询，再设置响应头并打开 {@link OutputStream}”顺序，
     * 保证查询阶段发生异常时能完整交给全局异常处理器输出结构化 JSON 错误。
     *
     * @param format   导出格式（{@code csv} 或 {@code xlsx}/{@code excel}，默认 {@code csv}）
     * @param request  当前 HTTP 请求
     * @param response 当前 HTTP 响应
     * @throws IOException 文件流写出失败
     */
    @GetMapping("/articles/export")
    @Operation(summary = "导出全量文章数据（支持 CSV 与 Excel）")
    public void exportArticles(
            @RequestParam(defaultValue = "csv") String format,
            HttpServletRequest request,
            HttpServletResponse response
    ) throws IOException {
        User admin = requireAdmin(request);
        String normalizedFormat = format == null ? "csv" : format.trim().toLowerCase(Locale.ROOT);
        if ("xlsx".equals(normalizedFormat) || "excel".equals(normalizedFormat)) {
            writeExcelResponse(admin, response);
            return;
        }
        if (!"csv".equals(normalizedFormat)) {
            throw BusinessException.validation("format", "仅支持导出 csv 或 xlsx 格式");
        }
        writeCsvResponse(admin, response);
    }

    /**
     * 导出管理后台全量文章为 Excel（{@code .xlsx}）报表文件。
     *
     * @param request  当前 HTTP 请求
     * @param response 当前 HTTP 响应
     * @throws IOException 工作簿写出失败
     */
    @GetMapping("/articles/export/excel")
    @Operation(summary = "导出全量文章为 Excel（.xlsx）文件")
    public void exportArticlesExcel(
            HttpServletRequest request,
            HttpServletResponse response
    ) throws IOException {
        User admin = requireAdmin(request);
        writeExcelResponse(admin, response);
    }

    /**
     * 获取管理后台分类列表（统计口径包含草稿与已发布全量文章，修复 10.19）。
     *
     * @param request 当前 HTTP 请求
     * @return 后台全量口径分类列表
     */
    @GetMapping("/categories")
    @Operation(summary = "获取管理后台分类列表（含草稿全量统计）")
    public ApiResponse<List<CategoryVo>> listCategories(HttpServletRequest request) {
        requireAdmin(request);
        return ApiResponse.success(
                VoMapper.toCategoryVos(categoryService.findAllWithAllArticleCount())
        );
    }

    /**
     * 创建新分类。
     *
     * @param body    分类创建请求体
     * @param request 当前 HTTP 请求
     * @return 创建结果
     */
    @PostMapping("/categories")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "创建文章分类")
    public ApiResponse<Map<String, Boolean>> createCategory(
            @Valid @RequestBody CategorySaveRequest body,
            HttpServletRequest request
    ) {
        User admin = requireAdmin(request);
        String result = categoryService.add(
                body.getName(),
                body.getDescription(),
                safeSortOrder(body.getSortOrder())
        );
        if (result != null) {
            throw BusinessException.validation(resolveCategoryErrorField(result), result);
        }
        LOGGER.info("[AdminController#createCategory] 分类创建成功，name={}，adminId={}",
                body.getName(), admin.getId());
        return ApiResponse.success(Map.of("created", true), "分类已创建");
    }

    /**
     * 更新指定分类信息。
     *
     * @param id      分类 ID
     * @param body    分类更新请求体
     * @param request 当前 HTTP 请求
     * @return 更新后的分类视图对象
     */
    @PutMapping("/categories/{id}")
    @Operation(summary = "更新指定文章分类")
    public ApiResponse<CategoryVo> updateCategory(
            @PathVariable @Positive(message = "id 必须是正整数") Integer id,
            @Valid @RequestBody CategorySaveRequest body,
            HttpServletRequest request
    ) {
        User admin = requireAdmin(request);
        Category existing = categoryService.findById(id);
        if (existing == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "分类不存在");
        }
        existing.setName(body.getName());
        existing.setDescription(body.getDescription());
        existing.setSortOrder(safeSortOrder(body.getSortOrder()));

        String result = categoryService.update(existing);
        if (result != null) {
            throw BusinessException.validation(resolveCategoryErrorField(result), result);
        }
        LOGGER.info("[AdminController#updateCategory] 分类更新成功，categoryId={}，adminId={}",
                id, admin.getId());
        return ApiResponse.success(VoMapper.toCategoryVo(existing), "分类已更新");
    }

    /**
     * 删除指定分类及其下级联文章与评论。
     *
     * @param id      分类 ID
     * @param request 当前 HTTP 请求
     * @return 被删除的分类 ID
     */
    @DeleteMapping("/categories/{id}")
    @Operation(summary = "删除指定文章分类")
    public ApiResponse<Map<String, Integer>> deleteCategory(
            @PathVariable @Positive(message = "id 必须是正整数") Integer id,
            HttpServletRequest request
    ) {
        User admin = requireAdmin(request);
        if (!categoryService.delete(id)) {
            throw new BusinessException(ErrorCode.DELETE_FAILED, "分类删除失败");
        }
        LOGGER.info("[AdminController#deleteCategory] 分类删除成功，categoryId={}，adminId={}",
                id, admin.getId());
        return ApiResponse.success(Map.of("id", id), "删除成功");
    }

    private void writeCsvResponse(User admin, HttpServletResponse response) throws IOException {
        List<Article> articles = articleService.findAll();
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(CSV_CONTENT_TYPE);
        response.setHeader("Content-Disposition", UploadFileDownloadUtil.buildContentDisposition("articles.csv"));
        OutputStream outputStream = response.getOutputStream();
        articleExportService.writeCsv(articles, outputStream);
        LOGGER.info("[AdminController#exportArticles] CSV 导出完成，count={}，adminId={}",
                articles == null ? 0 : articles.size(), admin.getId());
    }

    private void writeExcelResponse(User admin, HttpServletResponse response) throws IOException {
        List<Article> articles = articleService.findAll();
        response.setContentType(EXCEL_CONTENT_TYPE);
        response.setHeader("Content-Disposition", UploadFileDownloadUtil.buildContentDisposition("articles.xlsx"));
        OutputStream outputStream = response.getOutputStream();
        articleExportService.writeExcel(articles, outputStream);
        LOGGER.info("[AdminController#exportArticlesExcel] Excel 导出完成，count={}，adminId={}",
                articles == null ? 0 : articles.size(), admin.getId());
    }

    private static User requireAdmin(HttpServletRequest request) {
        User user = CurrentPrincipal.require(request);
        if (!user.isAdmin()) {
            throw new BusinessException(ErrorCode.ADMIN_REQUIRED);
        }
        return user;
    }

    private static String resolveCategoryErrorField(String message) {
        return message.contains("描述") ? "description" : "name";
    }

    private static int safeSortOrder(Integer sortOrder) {
        return sortOrder == null ? 0 : Math.max(sortOrder, 0);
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
}
