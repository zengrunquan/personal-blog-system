package com.blog.vo;

import com.blog.api.response.PageResult;
import com.blog.api.upload.UploadStorage;
import com.blog.entity.Article;
import com.blog.entity.Category;
import com.blog.entity.Comment;
import com.blog.entity.User;
import com.github.pagehelper.PageInfo;

import java.util.Collections;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 领域实体与对外展示 VO 转换器。
 * <p>
 * 保证所有控制器返回的数据对象与数据库实体彻底解耦，避免暴露密码哈希等内部字段。
 */
public final class VoMapper {

    private VoMapper() {
    }

    /**
     * 将用户实体转换为脱敏后的 {@link UserVo}。
     *
     * @param user 用户实体
     * @return 用户视图对象
     */
    public static UserVo toUserVo(User user) {
        if (user == null) {
            return null;
        }
        return new UserVo(
                user.getId(),
                user.getUsername(),
                user.getNickname(),
                user.getEmail(),
                user.getAvatar(),
                user.getBio(),
                user.getRole(),
                user.getStatus(),
                user.getCreateTime()
        );
    }

    /**
     * 将文章实体转换为 {@link ArticleVo}。
     *
     * @param article 文章实体
     * @return 文章视图对象
     */
    public static ArticleVo toArticleVo(Article article) {
        if (article == null) {
            return null;
        }
        ArticleVo vo = new ArticleVo();
        vo.setId(article.getId());
        vo.setTitle(article.getTitle());
        vo.setContent(article.getContent());
        vo.setSummary(article.getSummary());
        vo.setCoverImage(article.getCoverImage());
        vo.setUserId(article.getUserId());
        vo.setCategoryId(article.getCategoryId());
        vo.setViewCount(article.getViewCount());
        vo.setStatus(article.getStatus());
        vo.setCreateTime(article.getCreateTime());
        vo.setUpdateTime(article.getUpdateTime());
        vo.setAuthorName(article.getAuthorName());
        vo.setAuthorNickname(article.getAuthorNickname());
        vo.setAuthorAvatar(article.getAuthorAvatar());
        vo.setCategoryName(article.getCategoryName());
        vo.setCommentCount(article.getCommentCount());
        return vo;
    }

    /**
     * 将分类实体转换为 {@link CategoryVo}。
     *
     * @param category 分类实体
     * @return 分类视图对象
     */
    public static CategoryVo toCategoryVo(Category category) {
        if (category == null) {
            return null;
        }
        CategoryVo vo = new CategoryVo();
        vo.setId(category.getId());
        vo.setName(category.getName());
        vo.setDescription(category.getDescription());
        vo.setSortOrder(category.getSortOrder());
        vo.setCreateTime(category.getCreateTime());
        vo.setArticleCount(category.getArticleCount());
        return vo;
    }

    /**
     * 将评论实体转换为 {@link CommentVo}。
     *
     * @param comment 评论实体
     * @return 评论视图对象
     */
    public static CommentVo toCommentVo(Comment comment) {
        if (comment == null) {
            return null;
        }
        CommentVo vo = new CommentVo();
        vo.setId(comment.getId());
        vo.setContent(comment.getContent());
        vo.setUserId(comment.getUserId());
        vo.setArticleId(comment.getArticleId());
        vo.setCreateTime(comment.getCreateTime());
        vo.setUserNickname(comment.getUserNickname());
        vo.setUserAvatar(comment.getUserAvatar());
        vo.setUsername(comment.getUsername());
        return vo;
    }

    /**
     * 将媒体上传结果转换为 {@link UploadVo}。
     *
     * @param result 上传结果
     * @return 上传视图对象
     */
    public static UploadVo toUploadVo(UploadStorage.UploadResult result) {
        if (result == null) {
            return null;
        }
        return new UploadVo(
                result.storedName,
                result.originalName,
                result.url,
                result.contentType,
                result.size
        );
    }

    public static List<UserVo> toUserVos(List<User> users) {
        if (users == null || users.isEmpty()) {
            return Collections.emptyList();
        }
        return users.stream().map(VoMapper::toUserVo).collect(Collectors.toList());
    }

    public static List<ArticleVo> toArticleVos(List<Article> articles) {
        if (articles == null || articles.isEmpty()) {
            return Collections.emptyList();
        }
        return articles.stream().map(VoMapper::toArticleVo).collect(Collectors.toList());
    }

    public static List<CategoryVo> toCategoryVos(List<Category> categories) {
        if (categories == null || categories.isEmpty()) {
            return Collections.emptyList();
        }
        return categories.stream().map(VoMapper::toCategoryVo).collect(Collectors.toList());
    }

    public static List<CommentVo> toCommentVos(List<Comment> comments) {
        if (comments == null || comments.isEmpty()) {
            return Collections.emptyList();
        }
        return comments.stream().map(VoMapper::toCommentVo).collect(Collectors.toList());
    }

    public static List<UploadVo> toUploadVos(List<UploadStorage.UploadResult> results) {
        if (results == null || results.isEmpty()) {
            return Collections.emptyList();
        }
        return results.stream().map(VoMapper::toUploadVo).collect(Collectors.toList());
    }

    /**
     * 将 PageHelper 分页结果 {@link PageInfo} 转换为统一分页视图 {@link PageResult}。
     *
     * @param pageInfo   PageHelper 分页结果
     * @param page       当前请求页码
     * @param pageSize   当前每页条数
     * @param listMapper 列表实体转 VO 函数
     * @param <E>        实体类型
     * @param <V>        视图类型
     * @return 统一分页响应对象
     */
    public static <E, V> PageResult<V> toPageResult(
            PageInfo<E> pageInfo,
            int page,
            int pageSize,
            Function<List<E>, List<V>> listMapper
    ) {
        List<E> source = pageInfo == null || pageInfo.getList() == null
                ? Collections.emptyList()
                : pageInfo.getList();
        long totalLong = pageInfo == null ? 0L : pageInfo.getTotal();
        int total = totalLong > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) Math.max(totalLong, 0L);
        return new PageResult<>(listMapper.apply(source), page, pageSize, total);
    }
}
