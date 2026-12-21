package com.blog.media.maintenance;

import com.blog.entity.Article;
import com.blog.entity.User;
import com.blog.media.model.ManagedMediaKey;
import com.blog.media.model.MediaAsset;
import com.blog.media.model.MediaReferenceType;
import com.blog.media.model.MediaStatus;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * 历史媒体回填事务协作接口。
 */
public interface MediaBackfillTransactionService {

    /**
     * 在只读事务内快照读取回填所需的全部用户与文章来源列。
     *
     * @return 数据源快照
     */
    SourceSnapshot loadSources();

    /**
     * 在同一写事务内锁定已有媒体资产、执行冲突检查计划、批量插入/协调元数据并写入业务引用。
     *
     * @param allKeys        全部涉及的站内媒体键集合
     * @param planner        在锁定已有资产后生成写入计划的函数
     * @param avatarByUser   用户头像引用映射
     * @param articleRefs    文章媒体引用映射
     */
    void applyBackfill(
            Set<ManagedMediaKey> allKeys,
            Function<Map<ManagedMediaKey, MediaAsset>, BackfillWritePlan> planner,
            Map<Integer, ManagedMediaKey> avatarByUser,
            Map<Integer, Map<ManagedMediaKey, Set<MediaReferenceType>>> articleRefs
    );

    /**
     * 回填数据源只读快照。
     */
    final class SourceSnapshot {
        private final List<User> users;
        private final List<Article> articles;

        public SourceSnapshot(List<User> users, List<Article> articles) {
            this.users = users;
            this.articles = articles;
        }

        public List<User> getUsers() {
            return users;
        }

        public List<Article> getArticles() {
            return articles;
        }
    }

    /**
     * 预检查完成后待写入的资产新增与协调更新计划。
     */
    final class BackfillWritePlan {
        private final Map<ManagedMediaKey, MediaAsset> resolvedAssets;
        private final List<MediaAsset> assetsToInsert;
        private final List<BackfillAssetUpdate> assetsToUpdate;

        public BackfillWritePlan(
                Map<ManagedMediaKey, MediaAsset> resolvedAssets,
                List<MediaAsset> assetsToInsert,
                List<BackfillAssetUpdate> assetsToUpdate
        ) {
            this.resolvedAssets = resolvedAssets;
            this.assetsToInsert = assetsToInsert;
            this.assetsToUpdate = assetsToUpdate;
        }

        public Map<ManagedMediaKey, MediaAsset> getResolvedAssets() {
            return resolvedAssets;
        }

        public List<MediaAsset> getAssetsToInsert() {
            return assetsToInsert;
        }

        public List<BackfillAssetUpdate> getAssetsToUpdate() {
            return assetsToUpdate;
        }
    }

    /**
     * 单条已有资产的回填协调任务。
     */
    final class BackfillAssetUpdate {
        private final MediaAsset existing;
        private final MediaAsset desired;
        private final MediaStatus expectedStatus;
        private final boolean fillOnlyMissing;

        public BackfillAssetUpdate(
                MediaAsset existing,
                MediaAsset desired,
                MediaStatus expectedStatus,
                boolean fillOnlyMissing
        ) {
            this.existing = existing;
            this.desired = desired;
            this.expectedStatus = expectedStatus;
            this.fillOnlyMissing = fillOnlyMissing;
        }

        public MediaAsset getExisting() {
            return existing;
        }

        public MediaAsset getDesired() {
            return desired;
        }

        public MediaStatus getExpectedStatus() {
            return expectedStatus;
        }

        public boolean isFillOnlyMissing() {
            return fillOnlyMissing;
        }
    }
}
