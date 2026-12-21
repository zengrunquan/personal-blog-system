package com.blog.media.service;

import com.blog.media.model.MediaReferenceType;

import java.util.Map;
import java.util.Set;

/**
 * 媒体业务引用同步服务接口。
 * <p>
 * 负责在业务写事务内校验受管媒体路径与可引用状态（10.12 / 10.13），
 * 替换用户头像与文章正文/封面的媒体引用，并激活允许转正的资产。
 */
public interface MediaReferenceService {

    /**
     * 解析并同步文章正文与封面引用的全部受管媒体资产。
     *
     * @param articleId        文章 ID
     * @param sanitizedContent 已清洗的文章正文 HTML
     * @param coverImage       文章封面 URL
     */
    void syncArticleReferences(int articleId, String sanitizedContent, String coverImage);

    /**
     * 按资产 ID 映射替换文章的媒体引用（供历史回填与同事务同步复用）。
     *
     * @param articleId      文章 ID
     * @param referencesById 媒体资产 ID 到引用类型集合的映射
     */
    void replaceArticleReferencesByAssetIds(
            int articleId,
            Map<Long, Set<MediaReferenceType>> referencesById
    );

    /**
     * 替换指定用户的头像媒体引用并按规则激活目标资产。
     *
     * @param userId  用户 ID
     * @param mediaId 头像媒体资产 ID
     */
    void replaceAvatarReference(int userId, long mediaId);
}
