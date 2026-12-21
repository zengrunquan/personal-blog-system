package com.blog.controller;

import com.blog.api.response.ApiResponse;
import com.blog.api.response.PageResult;
import com.blog.api.security.CurrentPrincipal;
import com.blog.api.upload.UploadStorage;
import com.blog.common.ErrorCode;
import com.blog.dto.PasswordChangeRequest;
import com.blog.dto.ProfileUpdateRequest;
import com.blog.entity.Article;
import com.blog.entity.User;
import com.blog.exception.BusinessException;
import com.blog.media.service.MediaUploadService;
import com.blog.service.ArticleService;
import com.blog.service.UserService;
import com.blog.vo.ArticleVo;
import com.blog.vo.UploadVo;
import com.blog.vo.UserVo;
import com.blog.vo.VoMapper;
import com.github.pagehelper.PageInfo;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import javax.servlet.http.HttpServletRequest;
import javax.validation.Valid;
import java.io.IOException;
import java.util.Map;
import java.util.Objects;

/**
 * 当前登录用户个人中心控制器。
 * <p>
 * 提供个人资料读取与修改、密码修改、个人文章分页筛选与头像单文件上传替换接口。
 */
@RestController
@RequestMapping("/api/me")
@Validated
@Tag(name = "个人中心接口", description = "当前用户资料管理、密码修改、我的文章与头像上传")
public class MeController {

    private static final Logger LOGGER = LoggerFactory.getLogger(MeController.class);
    private static final int DEFAULT_PAGE = 1;

    private final UserService userService;
    private final ArticleService articleService;
    private final MediaUploadService mediaUploadService;

    @Autowired
    public MeController(
            UserService userService,
            ArticleService articleService,
            MediaUploadService mediaUploadService
    ) {
        this.userService = Objects.requireNonNull(userService, "userService 不能为空");
        this.articleService = Objects.requireNonNull(articleService, "articleService 不能为空");
        this.mediaUploadService = Objects.requireNonNull(mediaUploadService, "mediaUploadService 不能为空");
    }

    /**
     * 获取当前登录用户的详细资料（脱敏）。
     *
     * @param request 当前 HTTP 请求
     * @return 当前用户视图对象
     */
    @GetMapping
    @Operation(summary = "获取当前用户资料")
    public ApiResponse<UserVo> profile(HttpServletRequest request) {
        User loginUser = CurrentPrincipal.require(request);
        User current = userService.findById(loginUser.getId());
        if (current == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "用户不存在");
        }
        return ApiResponse.success(VoMapper.toUserVo(current));
    }

    /**
     * 更新当前登录用户的昵称、邮箱与个人寄语。
     *
     * @param body    资料更新请求体
     * @param request 当前 HTTP 请求
     * @return 更新后的用户视图对象
     */
    @PutMapping
    @Operation(summary = "更新当前用户资料")
    public ApiResponse<UserVo> updateProfile(
            @Valid @RequestBody ProfileUpdateRequest body,
            HttpServletRequest request
    ) {
        User loginUser = CurrentPrincipal.require(request);
        User current = userService.findById(loginUser.getId());
        if (current == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "用户不存在");
        }

        String trimmedBio = body.getBio() == null ? null : body.getBio().trim();
        current.setNickname(body.getNickname().trim());
        current.setEmail(body.getEmail().trim());
        // 空寄语统一存 null，展示层自动回退到系统默认文案。
        current.setBio(trimmedBio == null || trimmedBio.isEmpty() ? null : trimmedBio);

        if (!userService.updateProfile(current)) {
            throw new BusinessException(ErrorCode.UPDATE_FAILED, "资料更新失败");
        }
        LOGGER.info("[MeController#updateProfile] 个人资料已更新，userId={}", loginUser.getId());
        return ApiResponse.success(VoMapper.toUserVo(current), "资料已更新");
    }

    /**
     * 修改当前登录用户密码。
     *
     * @param body    改密请求体
     * @param request 当前 HTTP 请求
     * @return 修改结果
     */
    @PutMapping("/password")
    @Operation(summary = "修改当前用户密码")
    public ApiResponse<Map<String, Boolean>> changePassword(
            @Valid @RequestBody PasswordChangeRequest body,
            HttpServletRequest request
    ) {
        User loginUser = CurrentPrincipal.require(request);
        String result = userService.changePassword(
                loginUser.getId(),
                body.getOldPassword(),
                body.getNewPassword()
        );
        if (result != null) {
            throw BusinessException.validation(
                    result.contains("新密码") ? "newPassword" : "oldPassword",
                    result
            );
        }
        LOGGER.info("[MeController#changePassword] 用户密码修改成功，userId={}", loginUser.getId());
        return ApiResponse.success(Map.of("changed", true), "密码修改成功");
    }

    /**
     * 分页查询当前登录用户的全部文章（含草稿与已发布，支持状态/分类/关键词筛选与排序）。
     *
     * @param page       页码（1–100000，默认 1）
     * @param pageNum    页码兼容别名
     * @param pageSize   每页条数（1–100，默认 10）
     * @param status     文章状态过滤（0-草稿，1-已发布）
     * @param category   分类 ID 过滤
     * @param categoryId 分类 ID 兼容别名
     * @param q          关键词过滤
     * @param keyword    关键词兼容别名
     * @param sortBy     白名单排序列
     * @param sortOrder  排序方向（asc/desc）
     * @param request    当前 HTTP 请求
     * @return 当前用户文章分页结果
     */
    @GetMapping("/articles")
    @Operation(summary = "分页查询当前用户的文章列表")
    public ApiResponse<PageResult<ArticleVo>> myArticles(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer pageNum,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) Integer status,
            @RequestParam(required = false) Integer category,
            @RequestParam(required = false) Integer categoryId,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String sortBy,
            @RequestParam(required = false) String sortOrder,
            HttpServletRequest request
    ) {
        User loginUser = CurrentPrincipal.require(request);
        int resolvedPage = page != null ? page : (pageNum != null ? pageNum : DEFAULT_PAGE);
        if (status != null && status != 0 && status != 1) {
            throw BusinessException.validation("status", "文章状态仅支持 0 或 1");
        }
        Integer resolvedCategoryId = category != null ? category : categoryId;
        if (resolvedCategoryId != null && resolvedCategoryId <= 0) {
            throw BusinessException.validation("category", "category 必须是正整数");
        }

        PageInfo<Article> pageInfo = articleService.findPageByCondition(
                status,
                resolvedCategoryId,
                loginUser.getId(),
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
     * 头像单文件上传并原子替换用户头像引用（使用 Spring {@link MultipartFile}）。
     *
     * @param file    头像图片文件（JPG/PNG/GIF/WebP，≤ 5MB）
     * @param request 当前 HTTP 请求
     * @return 新头像媒体信息
     * @throws IOException 文件写入或元数据入库失败
     */
    @PostMapping(value = "/avatar", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "上传并替换当前用户头像")
    public ApiResponse<UploadVo> uploadAvatar(
            @RequestParam("file") MultipartFile file,
            HttpServletRequest request
    ) throws IOException {
        User user = CurrentPrincipal.require(request);
        try {
            UploadStorage.UploadResult uploaded = mediaUploadService.replaceAvatar(
                    file,
                    user.getId(),
                    request.getContextPath()
            );
            LOGGER.info("[MeController#uploadAvatar] 用户头像替换成功，userId={}，storedName={}",
                    user.getId(), uploaded.storedName);
            return ApiResponse.success(VoMapper.toUploadVo(uploaded), "头像已更新");
        } catch (IllegalArgumentException e) {
            throw BusinessException.validation("file", e.getMessage());
        }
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
