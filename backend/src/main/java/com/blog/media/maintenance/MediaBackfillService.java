package com.blog.media.maintenance;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.StringJoiner;

/**
 * 历史媒体回填服务接口；dry-run 只读，apply 只新增/补齐元数据和引用，不改动物理文件。
 */
public interface MediaBackfillService {

    /**
     * 执行历史媒体回填扫描。
     *
     * @param apply {@code false} 为只读 dry-run；{@code true} 为事务化写入元数据和引用
     * @return 回填执行摘要报告
     * @throws IOException 存储目录或数据源读取失败
     */
    BackfillReport run(boolean apply) throws IOException;

    /**
     * 历史媒体回填报告。
     */
    final class BackfillReport {
        private final String storageRoot;
        private final String sourceSummary;
        private final int usersScanned;
        private final int articlesScanned;
        private final int filesScanned;
        private final int activeAssets;
        private final int protectedAssets;
        private final int missingBinary;
        private final int referencesCreated;
        private final int manualReview;
        private final int duplicateKeys;
        private final int hashFailures;

        private BackfillReport(Builder builder) {
            this.storageRoot = builder.storageRoot;
            this.sourceSummary = builder.sourceSummary;
            this.usersScanned = builder.usersScanned;
            this.articlesScanned = builder.articlesScanned;
            this.filesScanned = builder.filesScanned;
            this.activeAssets = builder.activeAssets;
            this.protectedAssets = builder.protectedAssets;
            this.missingBinary = builder.missingBinary;
            this.referencesCreated = builder.referencesCreated;
            this.manualReview = builder.manualReview;
            this.duplicateKeys = builder.duplicateKeys;
            this.hashFailures = builder.hashFailures;
        }

        public static Builder builder() {
            return new Builder();
        }

        public String getStorageRoot() {
            return storageRoot;
        }

        public String getSourceSummary() {
            return sourceSummary;
        }

        public int getUsersScanned() {
            return usersScanned;
        }

        public int getArticlesScanned() {
            return articlesScanned;
        }

        public int getFilesScanned() {
            return filesScanned;
        }

        public int getActiveAssets() {
            return activeAssets;
        }

        public int getProtectedAssets() {
            return protectedAssets;
        }

        public int getMissingBinary() {
            return missingBinary;
        }

        public int getReferencesCreated() {
            return referencesCreated;
        }

        public int getManualReview() {
            return manualReview;
        }

        public int getDuplicateKeys() {
            return duplicateKeys;
        }

        public int getHashFailures() {
            return hashFailures;
        }

        public Map<String, Object> asMap() {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("storageRoot", storageRoot);
            result.put("sourceSummary", sourceSummary);
            result.put("usersScanned", usersScanned);
            result.put("articlesScanned", articlesScanned);
            result.put("filesScanned", filesScanned);
            result.put("activeAssets", activeAssets);
            result.put("protectedAssets", protectedAssets);
            result.put("missingBinary", missingBinary);
            result.put("referencesCreated", referencesCreated);
            result.put("manualReview", manualReview);
            result.put("duplicateKeys", duplicateKeys);
            result.put("hashFailures", hashFailures);
            return result;
        }

        @Override
        public String toString() {
            StringJoiner values = new StringJoiner(", ", "{", "}");
            for (Map.Entry<String, Object> entry : asMap().entrySet()) {
                values.add(entry.getKey() + "=" + entry.getValue());
            }
            return values.toString();
        }

        public static final class Builder {
            private String storageRoot;
            private String sourceSummary;
            private int usersScanned;
            private int articlesScanned;
            private int filesScanned;
            private int activeAssets;
            private int protectedAssets;
            private int missingBinary;
            private int referencesCreated;
            private int manualReview;
            private int duplicateKeys;
            private int hashFailures;

            public Builder storageRoot(String value) {
                this.storageRoot = value;
                return this;
            }

            public Builder sourceSummary(String value) {
                this.sourceSummary = value;
                return this;
            }

            public Builder usersScanned(int value) {
                this.usersScanned = value;
                return this;
            }

            public Builder articlesScanned(int value) {
                this.articlesScanned = value;
                return this;
            }

            public Builder filesScanned(int value) {
                this.filesScanned = value;
                return this;
            }

            public Builder activeAssets(int value) {
                this.activeAssets = value;
                return this;
            }

            public Builder protectedAssets(int value) {
                this.protectedAssets = value;
                return this;
            }

            public Builder missingBinary(int value) {
                this.missingBinary = value;
                return this;
            }

            public Builder referencesCreated(int value) {
                this.referencesCreated = value;
                return this;
            }

            public Builder manualReview(int value) {
                this.manualReview = value;
                return this;
            }

            public Builder duplicateKeys(int value) {
                this.duplicateKeys = value;
                return this;
            }

            public Builder hashFailures(int value) {
                this.hashFailures = value;
                return this;
            }

            public BackfillReport build() {
                return new BackfillReport(this);
            }
        }
    }
}
