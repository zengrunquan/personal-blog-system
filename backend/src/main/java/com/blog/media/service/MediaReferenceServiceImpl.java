package com.blog.media.service;

import com.blog.mapper.MediaMapper;
import com.blog.media.model.ManagedMediaKey;
import com.blog.media.model.MediaAsset;
import com.blog.media.model.MediaReference;
import com.blog.media.model.MediaReferenceType;
import com.blog.media.model.MediaType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 媒体业务引用同步服务实现。
 * <p>
 * 强制执行两项核心安全不变量：
 * <ul>
 *     <li>修复 10.12：规范化合法 query/fragment 后提取受管媒体，对无法安全解析的疑似站内路径显式报错；</li>
 *     <li>修复 10.13：加行锁校验资产状态，永久拒绝 {@code DELETING}/{@code DELETE_FAILED}/{@code DELETED}
 *         被业务请求重新引用或激活为 {@code ACTIVE}。</li>
 * </ul>
 */
@Service
public class MediaReferenceServiceImpl implements MediaReferenceService {

    private static final Logger LOGGER = LoggerFactory.getLogger(MediaReferenceServiceImpl.class);
    private final MediaMapper mediaMapper;

    @Autowired
    public MediaReferenceServiceImpl(MediaMapper mediaMapper) {
        this.mediaMapper = Objects.requireNonNull(mediaMapper, "mediaMapper 不能为空");
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void syncArticleReferences(int articleId, String sanitizedContent, String coverImage) {
        MediaReferenceExtractor.ExtractionResult extractedResult =
                MediaReferenceExtractor.extractDetailed(sanitizedContent, coverImage);
        if (extractedResult.hasInvalidManagedUrls()) {
            throw new IllegalArgumentException(
                    "文章包含无法安全解析的站内媒体路径或非法封面类型，articleId=" + articleId
                            + "，urls=" + extractedResult.getInvalidManagedUrls()
            );
        }

        Map<ManagedMediaKey, Set<MediaReferenceType>> extracted = extractedResult.getReferences();
        if (extracted.isEmpty()) {
            mediaMapper.deleteArticleReferencesByArticleId(articleId);
            return;
        }

        List<ManagedMediaKey> sortedKeys = new ArrayList<>(extracted.keySet());
        sortedKeys.sort(Comparator.comparing(ManagedMediaKey::toString));
        List<MediaAsset> assets = mediaMapper.selectByKeysForUpdate(sortedKeys);
        Map<ManagedMediaKey, MediaAsset> assetsByKey = new HashMap<>();
        if (assets != null) {
            for (MediaAsset asset : assets) {
                if (asset != null && asset.getMediaType() != null && asset.getUrlFileName() != null) {
                    assetsByKey.put(
                            new ManagedMediaKey(asset.getMediaType(), asset.getUrlFileName()),
                            asset
                    );
                }
            }
        }

        Map<Long, MediaAsset> lockedAssetsById = new LinkedHashMap<>();
        Map<Long, Set<MediaReferenceType>> referencesById = new LinkedHashMap<>();
        for (ManagedMediaKey key : sortedKeys) {
            MediaAsset asset = assetsByKey.get(key);
            if (asset == null || asset.getId() == null) {
                throw new IllegalStateException(
                        "文章引用的媒体资产不存在，articleId=" + articleId + "，media=" + key
                );
            }
            ensureReferenceable(asset, asset.getId());
            Set<MediaReferenceType> types = extracted.get(key);
            Set<MediaReferenceType> validatedTypes = EnumSet.noneOf(MediaReferenceType.class);
            for (MediaReferenceType type : types) {
                ensureReferenceType(asset, type, asset.getId());
                validatedTypes.add(type);
            }
            lockedAssetsById.put(asset.getId(), asset);
            referencesById.computeIfAbsent(asset.getId(), ignored -> EnumSet.noneOf(MediaReferenceType.class))
                    .addAll(validatedTypes);
        }

        persistArticleReferences(articleId, referencesById, lockedAssetsById);
        LOGGER.debug(
                "[MediaReferenceServiceImpl#syncArticleReferences] 同步文章媒体引用完成，articleId={}，referenceCount={}",
                articleId,
                referencesById.size()
        );
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void replaceArticleReferencesByAssetIds(
            int articleId,
            Map<Long, Set<MediaReferenceType>> referencesById
    ) {
        Map<Long, Set<MediaReferenceType>> safeReferences = referencesById == null
                ? Collections.emptyMap()
                : referencesById;
        List<Long> sortedMediaIds = new ArrayList<>();
        for (Long mediaId : safeReferences.keySet()) {
            if (mediaId == null || mediaId <= 0) {
                throw new IllegalArgumentException("文章媒体引用缺少合法媒体 ID");
            }
            sortedMediaIds.add(mediaId);
        }
        sortedMediaIds.sort(Long::compareTo);

        Map<Long, MediaAsset> lockedAssetsById = new LinkedHashMap<>();
        for (Long mediaId : sortedMediaIds) {
            MediaAsset asset = mediaMapper.selectByIdForUpdate(mediaId);
            if (asset == null) {
                throw new IllegalStateException("媒体资产不存在，mediaId=" + mediaId);
            }
            ensureReferenceable(asset, mediaId);
            Set<MediaReferenceType> types = safeReferences.get(mediaId);
            if (types == null || types.isEmpty()) {
                throw new IllegalArgumentException("文章媒体引用类型集合不能为空，mediaId=" + mediaId);
            }
            for (MediaReferenceType type : types) {
                if (type != MediaReferenceType.ARTICLE_CONTENT && type != MediaReferenceType.ARTICLE_COVER) {
                    throw new IllegalArgumentException("文章引用类型不合法：" + type);
                }
                ensureReferenceType(asset, type, mediaId);
            }
            lockedAssetsById.put(mediaId, asset);
        }

        persistArticleReferences(articleId, safeReferences, lockedAssetsById);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void replaceAvatarReference(int userId, long mediaId) {
        MediaAsset asset = mediaMapper.selectByIdForUpdate(mediaId);
        if (asset == null) {
            throw new IllegalStateException("头像媒体资产不存在，mediaId=" + mediaId);
        }
        ensureReferenceable(asset, mediaId);
        ensureReferenceType(asset, MediaReferenceType.USER_AVATAR, mediaId);

        mediaMapper.deleteAvatarReferencesByUserId(userId);
        mediaMapper.insertReference(MediaReference.forUserAvatar(mediaId, userId));
        activateIfNeeded(asset);
    }

    private void persistArticleReferences(
            int articleId,
            Map<Long, Set<MediaReferenceType>> referencesById,
            Map<Long, MediaAsset> lockedAssetsById
    ) {
        mediaMapper.deleteArticleReferencesByArticleId(articleId);
        if (referencesById.isEmpty()) {
            return;
        }
        List<Long> sortedMediaIds = new ArrayList<>(referencesById.keySet());
        sortedMediaIds.sort(Long::compareTo);

        List<MediaReference> toInsert = new ArrayList<>();
        for (Long mediaId : sortedMediaIds) {
            Set<MediaReferenceType> types = referencesById.get(mediaId);
            if (types == null) {
                continue;
            }
            for (MediaReferenceType type : types) {
                toInsert.add(MediaReference.forArticle(mediaId, type, articleId));
            }
        }
        if (!toInsert.isEmpty()) {
            mediaMapper.batchInsertReferences(toInsert);
        }
        for (Long mediaId : sortedMediaIds) {
            MediaAsset asset = lockedAssetsById.get(mediaId);
            if (asset != null) {
                activateIfNeeded(asset);
            }
        }
    }

    private void ensureReferenceable(MediaAsset asset, long mediaId) {
        if (asset.getStatus() == null || !asset.getStatus().isReferenceable()) {
            throw new IllegalStateException(
                    "媒体资产已进入删除隔离或已删除状态，禁止重新引用，mediaId=" + mediaId
                            + "，status=" + asset.getStatus()
            );
        }
    }

    private void ensureReferenceType(MediaAsset asset, MediaReferenceType referenceType, long mediaId) {
        if (referenceType == null) {
            throw new IllegalArgumentException("媒体引用类型不能为空，mediaId=" + mediaId);
        }
        MediaType mediaType = asset.getMediaType();
        boolean valid = referenceType == MediaReferenceType.USER_AVATAR
                ? mediaType == MediaType.AVATAR
                : referenceType == MediaReferenceType.ARTICLE_COVER
                ? mediaType == MediaType.ARTICLE_IMAGE
                : mediaType == MediaType.AVATAR
                || mediaType == MediaType.ARTICLE_IMAGE
                || mediaType == MediaType.ATTACHMENT;
        if (!valid) {
            throw new IllegalArgumentException(
                    "媒体引用类型与媒体资产类型不匹配，mediaId=" + mediaId
                            + "，mediaType=" + mediaType
                            + "，referenceType=" + referenceType
            );
        }
    }

    private void activateIfNeeded(MediaAsset asset) {
        if (asset.getStatus() == null || !asset.getStatus().shouldActivateOnReference()) {
            return;
        }
        int updated = mediaMapper.activateAssetIfAllowed(asset.getId());
        if (updated != 1) {
            throw new IllegalStateException(
                    "媒体资产状态已变更，无法激活为 ACTIVE，mediaId=" + asset.getId()
                            + "，previousStatus=" + asset.getStatus()
            );
        }
    }
}
