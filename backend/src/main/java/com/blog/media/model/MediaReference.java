package com.blog.media.model;

import java.time.Instant;
import java.util.Objects;

/**
 * 媒体业务引用实体，对应 {@code media_reference} 表。
 * <p>
 * 用于记录用户头像、文章正文与文章封面对媒体资产的强关联关系，支撑共享引用保护与延迟清理。
 */
public class MediaReference {

    /** 引用记录主键 ID */
    private Long id;

    /** 关联的媒体资产 ID */
    private Long mediaId;

    /** 引用类型：USER_AVATAR / ARTICLE_CONTENT / ARTICLE_COVER */
    private MediaReferenceType referenceType;

    /** 关联的用户 ID（仅 USER_AVATAR 有效） */
    private Integer userId;

    /** 关联的文章 ID（仅 ARTICLE_CONTENT / ARTICLE_COVER 有效） */
    private Integer articleId;

    /** 引用创建时间 */
    private Instant createTime;

    /**
     * 无参构造方法，供 MyBatis 结果映射使用。
     */
    public MediaReference() {
    }

    /**
     * 构造用户头像引用记录。
     *
     * @param mediaId 媒体资产 ID
     * @param userId  用户 ID
     * @return 用户头像引用实体
     */
    public static MediaReference forUserAvatar(Long mediaId, Integer userId) {
        MediaReference reference = new MediaReference();
        reference.setMediaId(Objects.requireNonNull(mediaId, "mediaId 不能为空"));
        reference.setReferenceType(MediaReferenceType.USER_AVATAR);
        reference.setUserId(Objects.requireNonNull(userId, "userId 不能为空"));
        reference.setArticleId(null);
        return reference;
    }

    /**
     * 构造文章正文或文章封面引用记录。
     *
     * @param mediaId       媒体资产 ID
     * @param referenceType 文章引用类型（ARTICLE_CONTENT 或 ARTICLE_COVER）
     * @param articleId     文章 ID
     * @return 文章媒体引用实体
     */
    public static MediaReference forArticle(
            Long mediaId,
            MediaReferenceType referenceType,
            Integer articleId
    ) {
        Objects.requireNonNull(mediaId, "mediaId 不能为空");
        Objects.requireNonNull(referenceType, "referenceType 不能为空");
        Objects.requireNonNull(articleId, "articleId 不能为空");
        if (referenceType != MediaReferenceType.ARTICLE_CONTENT
                && referenceType != MediaReferenceType.ARTICLE_COVER) {
            throw new IllegalArgumentException("文章引用类型不合法：" + referenceType);
        }
        MediaReference reference = new MediaReference();
        reference.setMediaId(mediaId);
        reference.setReferenceType(referenceType);
        reference.setUserId(null);
        reference.setArticleId(articleId);
        return reference;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getMediaId() {
        return mediaId;
    }

    public void setMediaId(Long mediaId) {
        this.mediaId = mediaId;
    }

    public MediaReferenceType getReferenceType() {
        return referenceType;
    }

    public void setReferenceType(MediaReferenceType referenceType) {
        this.referenceType = referenceType;
    }

    public Integer getUserId() {
        return userId;
    }

    public void setUserId(Integer userId) {
        this.userId = userId;
    }

    public Integer getArticleId() {
        return articleId;
    }

    public void setArticleId(Integer articleId) {
        this.articleId = articleId;
    }

    public Instant getCreateTime() {
        return createTime;
    }

    public void setCreateTime(Instant createTime) {
        this.createTime = createTime;
    }
}
