package com.blog.media.maintenance;

import com.blog.entity.Article;
import com.blog.entity.User;
import com.blog.mapper.ArticleMapper;
import com.blog.mapper.MediaMapper;
import com.blog.mapper.UserMapper;
import com.blog.media.model.ManagedMediaKey;
import com.blog.media.model.MediaAsset;
import com.blog.media.model.MediaReferenceType;
import com.blog.media.service.MediaReferenceService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * 历史媒体回填事务协作实现（基于 MyBatis Mapper 与 Spring 声明式事务）。
 */
@Service
public class MediaBackfillTransactionServiceImpl implements MediaBackfillTransactionService {

    private static final int EXISTING_ASSET_BATCH_SIZE = 300;

    private final UserMapper userMapper;
    private final ArticleMapper articleMapper;
    private final MediaMapper mediaMapper;
    private final MediaReferenceService mediaReferenceService;

    @Autowired
    public MediaBackfillTransactionServiceImpl(
            UserMapper userMapper,
            ArticleMapper articleMapper,
            MediaMapper mediaMapper,
            MediaReferenceService mediaReferenceService
    ) {
        this.userMapper = Objects.requireNonNull(userMapper, "userMapper 不能为空");
        this.articleMapper = Objects.requireNonNull(articleMapper, "articleMapper 不能为空");
        this.mediaMapper = Objects.requireNonNull(mediaMapper, "mediaMapper 不能为空");
        this.mediaReferenceService = Objects.requireNonNull(
                mediaReferenceService, "mediaReferenceService 不能为空"
        );
    }

    @Override
    @Transactional(readOnly = true)
    public SourceSnapshot loadSources() {
        List<User> users = userMapper.selectAllForBackfill();
        List<Article> articles = articleMapper.selectAllForBackfill();
        if (users == null || articles == null) {
            throw new IllegalStateException("回填数据源返回空结果集合");
        }
        return new SourceSnapshot(users, articles);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void applyBackfill(
            Set<ManagedMediaKey> allKeys,
            Function<Map<ManagedMediaKey, MediaAsset>, BackfillWritePlan> planner,
            Map<Integer, ManagedMediaKey> avatarByUser,
            Map<Integer, Map<ManagedMediaKey, Set<MediaReferenceType>>> articleRefs
    ) {
        Map<ManagedMediaKey, MediaAsset> existingAssets = loadExisting(allKeys);
        BackfillWritePlan plan = planner.apply(existingAssets);

        for (MediaAsset asset : plan.getAssetsToInsert()) {
            int inserted = mediaMapper.insertAsset(asset);
            if (inserted <= 0 || asset.getId() == null) {
                throw new IllegalStateException("回填新增媒体资产未生成有效 ID");
            }
        }
        for (BackfillAssetUpdate update : plan.getAssetsToUpdate()) {
            int updated = mediaMapper.reconcileBackfillAsset(
                    update.getDesired(),
                    update.getExpectedStatus(),
                    update.isFillOnlyMissing()
            );
            if (updated != 1) {
                throw new IllegalStateException(
                        "回填资产状态已变化或不存在，mediaId=" + update.getDesired().getId()
                                + "，expectedStatus=" + update.getExpectedStatus()
                );
            }
            update.getExisting().setStatus(update.getDesired().getStatus());
        }

        Map<ManagedMediaKey, MediaAsset> resolvedAssets = plan.getResolvedAssets();
        for (Map.Entry<Integer, ManagedMediaKey> entry : avatarByUser.entrySet()) {
            MediaAsset asset = resolvedAssets.get(entry.getValue());
            if (asset == null || asset.getId() == null) {
                throw new IllegalStateException("历史头像缺少媒体资产，userId=" + entry.getKey());
            }
            mediaReferenceService.replaceAvatarReference(entry.getKey(), asset.getId());
        }

        for (Map.Entry<Integer, Map<ManagedMediaKey, Set<MediaReferenceType>>> article
                : articleRefs.entrySet()) {
            Map<Long, Set<MediaReferenceType>> byId = new LinkedHashMap<>();
            for (Map.Entry<ManagedMediaKey, Set<MediaReferenceType>> reference
                    : article.getValue().entrySet()) {
                MediaAsset asset = resolvedAssets.get(reference.getKey());
                if (asset == null || asset.getId() == null) {
                    throw new IllegalStateException(
                            "历史文章引用缺少媒体资产，articleId=" + article.getKey()
                    );
                }
                byId.put(asset.getId(), reference.getValue());
            }
            mediaReferenceService.replaceArticleReferencesByAssetIds(article.getKey(), byId);
        }
    }

    private Map<ManagedMediaKey, MediaAsset> loadExisting(Set<ManagedMediaKey> keys) {
        Map<ManagedMediaKey, MediaAsset> result = new HashMap<>();
        List<ManagedMediaKey> sorted = new ArrayList<>(keys);
        sorted.sort(Comparator.comparing(ManagedMediaKey::toString));
        for (int start = 0; start < sorted.size(); start += EXISTING_ASSET_BATCH_SIZE) {
            int end = Math.min(start + EXISTING_ASSET_BATCH_SIZE, sorted.size());
            List<ManagedMediaKey> batch = new ArrayList<>(sorted.subList(start, end));
            List<MediaAsset> existing = mediaMapper.selectByKeysForUpdate(batch);
            if (existing == null) {
                continue;
            }
            for (MediaAsset asset : existing) {
                if (asset != null && asset.getUrlFileName() != null && asset.getMediaType() != null) {
                    result.put(
                            new ManagedMediaKey(asset.getMediaType(), asset.getUrlFileName()),
                            asset
                    );
                }
            }
        }
        return result;
    }
}
