package com.blog.controller;

import com.blog.api.response.ApiResponse;
import com.blog.api.security.CurrentPrincipal;
import com.blog.common.ErrorCode;
import com.blog.dto.CommentCreateRequest;
import com.blog.entity.Article;
import com.blog.entity.User;
import com.blog.exception.BusinessException;
import com.blog.service.ArticleService;
import com.blog.service.CommentService;
import com.blog.vo.CommentVo;
import com.blog.vo.VoMapper;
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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;
import javax.validation.Valid;
import javax.validation.constraints.Positive;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 文章评论 RESTful 控制器。
 * <p>
 * 强制执行 10.14 草稿评论权限矩阵：普通用户对他人的草稿返回 404 防存在性探测，
 * 作者或管理员对草稿发表评论返回 400 {@link ErrorCode#DRAFT_COMMENT_FORBIDDEN}。
 */
@RestController
@RequestMapping("/api")
@Validated
@Tag(name = "评论接口", description = "文章评论查询、发表与删除")
public class CommentController {

    private static final Logger LOGGER = LoggerFactory.getLogger(CommentController.class);

    private final CommentService commentService;
    private final ArticleService articleService;

    @Autowired
    public CommentController(CommentService commentService, ArticleService articleService) {
        this.commentService = Objects.requireNonNull(commentService, "commentService 不能为空");
        this.articleService = Objects.requireNonNull(articleService, "articleService 不能为空");
    }

    /**
     * 查询指定可见文章的评论列表（他人不可见草稿统一返回 404）。
     *
     * @param articleId 文章 ID
     * @param request   当前 HTTP 请求
     * @return 评论列表
     */
    @GetMapping("/articles/{articleId}/comments")
    @Operation(summary = "查询文章评论列表")
    public ApiResponse<List<CommentVo>> listByArticle(
            @PathVariable @Positive(message = "articleId 必须是正整数") Integer articleId,
            HttpServletRequest request
    ) {
        User viewer = CurrentPrincipal.optional(request);
        Integer viewerId = viewer == null ? null : viewer.getId();
        boolean isAdmin = viewer != null && viewer.isAdmin();

        Article visible = articleService.findVisibleById(articleId, viewerId, isAdmin);
        if (visible == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "文章不存在");
        }
        return ApiResponse.success(VoMapper.toCommentVos(commentService.findByArticleId(articleId)));
    }

    /**
     * 为指定已发布文章发表评论（严格执行 10.14 草稿评论权限矩阵）。
     *
     * @param articleId 文章 ID
     * @param body      评论请求体
     * @param request   当前 HTTP 请求
     * @return 所属文章 ID
     */
    @PostMapping("/articles/{articleId}/comments")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "发表文章评论")
    public ApiResponse<Map<String, Integer>> create(
            @PathVariable @Positive(message = "articleId 必须是正整数") Integer articleId,
            @Valid @RequestBody CommentCreateRequest body,
            HttpServletRequest request
    ) {
        User user = CurrentPrincipal.require(request);
        String result = commentService.addComment(
                body.getContent().trim(),
                user.getId(),
                user.isAdmin(),
                articleId
        );
        if (result != null) {
            throw BusinessException.validation("content", result);
        }
        LOGGER.info("[CommentController#create] 评论发表成功，articleId={}，userId={}", articleId, user.getId());
        return ApiResponse.success(Map.of("articleId", articleId), "评论已发表");
    }

    /**
     * 删除指定评论（仅评论作者或管理员有权删除）。
     *
     * @param id      评论 ID
     * @param request 当前 HTTP 请求
     * @return 被删除的评论 ID
     */
    @DeleteMapping("/comments/{id}")
    @Operation(summary = "删除指定评论")
    public ApiResponse<Map<String, Integer>> delete(
            @PathVariable @Positive(message = "id 必须是正整数") Integer id,
            HttpServletRequest request
    ) {
        User user = CurrentPrincipal.require(request);
        if (!commentService.delete(id, user.getId(), user.isAdmin())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "评论不存在或没有删除权限");
        }
        LOGGER.info("[CommentController#delete] 评论删除成功，commentId={}，operatorId={}", id, user.getId());
        return ApiResponse.success(Map.of("id", id), "评论已删除");
    }
}
