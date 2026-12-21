package com.blog.media.maintenance;

import com.blog.api.upload.UploadPolicy;
import com.blog.entity.Article;
import com.blog.entity.User;
import com.blog.media.model.ManagedMediaKey;
import com.blog.media.model.MediaAsset;
import com.blog.media.model.MediaReferenceType;
import com.blog.media.model.MediaStatus;
import com.blog.media.model.MediaType;
import com.blog.media.service.ManagedMediaUrlParser;
import com.blog.media.service.MediaReferenceExtractor;
import com.blog.media.storage.StorageRootResolver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * 历史媒体回填服务实现；dry-run 只读，apply 通过 Spring 声明式事务写入元数据与引用，不改动物理文件。
 */
@Service
public class MediaBackfillServiceImpl implements MediaBackfillService {

    private static final Logger LOGGER = LoggerFactory.getLogger(MediaBackfillServiceImpl.class);

    private final MediaBackfillTransactionService transactionService;
    private final Path configuredStorageRoot;
    private final Clock clock;

    @Autowired
    public MediaBackfillServiceImpl(
            MediaBackfillTransactionService transactionService,
            @Value("${blog.upload.dir:}") String configuredUploadDir,
            Clock clock
    ) {
        this(
                transactionService,
                configuredUploadDir == null || configuredUploadDir.trim().isEmpty()
                        ? null
                        : Path.of(configuredUploadDir.trim()),
                clock
        );
    }

    public MediaBackfillServiceImpl(
            MediaBackfillTransactionService transactionService,
            Path storageRoot,
            Clock clock
    ) {
        this.transactionService = Objects.requireNonNull(
                transactionService, "transactionService 不能为空"
        );
        this.configuredStorageRoot = storageRoot == null
                ? null
                : storageRoot.toAbsolutePath().normalize();
        this.clock = Objects.requireNonNull(clock, "clock 不能为空");
    }

    @Override
    public BackfillReport run(boolean apply) throws IOException {
        Path storageRoot = resolveStorageRoot();
        MediaBackfillTransactionService.SourceSnapshot sources = loadSources();
        ReferenceIndex references = collectReferences(sources.getUsers(), sources.getArticles());
        ScanResult scan = scanFiles(storageRoot);
        BackfillReport.Builder report = BackfillReport.builder()
                .storageRoot(storageRoot.toString())
                .sourceSummary(transactionService.getClass().getSimpleName())
                .usersScanned(sources.getUsers().size())
                .articlesScanned(sources.getArticles().size())
                .filesScanned(scan.filesScanned)
                .manualReview(scan.manualReview + references.manualReview)
                .duplicateKeys(scan.duplicateKeys)
                .hashFailures(scan.hashFailures)
                .referencesCreated(references.referenceCount());

        classify(scan, references, report);
        if (apply) {
            apply(scan, references);
        }
        return report.build();
    }

    private MediaBackfillTransactionService.SourceSnapshot loadSources() throws IOException {
        try {
            MediaBackfillTransactionService.SourceSnapshot snapshot = transactionService.loadSources();
            if (snapshot == null) {
                throw new IOException("回填数据源事务未返回快照");
            }
            return snapshot;
        } catch (RuntimeException error) {
            LOGGER.error("[MediaBackfillServiceImpl#loadSources] 读取回填数据源失败，已停止回填", error);
            throw new IOException("读取回填数据源失败，已停止回填", error);
        }
    }

    private ReferenceIndex collectReferences(List<User> users, List<Article> articles) {
        ReferenceIndex index = new ReferenceIndex();
        for (User user : users) {
            if (user == null || user.getId() == null) {
                continue;
            }
            Optional<ManagedMediaKey> avatarKey = ManagedMediaUrlParser.tryParse(user.getAvatar());
            if (avatarKey.isPresent()) {
                if (avatarKey.get().getMediaType() == MediaType.AVATAR) {
                    index.addAvatar(user.getId(), avatarKey.get());
                } else {
                    index.manualReview++;
                }
            } else if (ManagedMediaUrlParser.isPotentialManagedUrl(user.getAvatar())) {
                index.manualReview++;
            }
        }
        for (Article article : articles) {
            if (article == null || article.getId() == null) {
                continue;
            }
            try {
                MediaReferenceExtractor.ExtractionResult extracted =
                        MediaReferenceExtractor.extractDetailed(
                                article.getContent(),
                                article.getCoverImage()
                        );
                index.manualReview += extracted.getInvalidManagedUrls().size();
                index.addArticle(article.getId(), extracted.getReferences());
            } catch (RuntimeException error) {
                index.manualReview++;
                LOGGER.error(
                        "[MediaBackfillServiceImpl#collectReferences] 解析历史文章媒体引用失败，articleId={}",
                        article.getId(),
                        error
                );
            }
        }
        return index;
    }

    private ScanResult scanFiles(Path storageRoot) throws IOException {
        ScanResult result = new ScanResult();
        scanDirectory(
                storageRoot.resolve("image"),
                result,
                Set.of(MediaType.AVATAR, MediaType.ARTICLE_IMAGE)
        );
        scanDirectory(storageRoot.resolve("file"), result, Set.of(MediaType.ATTACHMENT));
        return result;
    }

    private void scanDirectory(
            Path directory,
            ScanResult result,
            Set<MediaType> allowedTypes
    ) throws IOException {
        if (!Files.isDirectory(directory)) {
            return;
        }
        try (Stream<Path> paths = Files.list(directory)) {
            paths.filter(Files::isRegularFile)
                    .sorted(Comparator.comparing(Path::toString))
                    .forEach(path -> scanFile(path, result, allowedTypes));
        } catch (IOException error) {
            throw new IOException("扫描历史媒体目录失败：" + directory, error);
        }
    }

    private void scanFile(Path path, ScanResult result, Set<MediaType> allowedTypes) {
        result.filesScanned++;
        ManagedMediaKey key = parsePhysicalKey(path.getFileName().toString(), allowedTypes);
        if (key == null) {
            result.manualReview++;
            return;
        }
        if (result.files.containsKey(key)) {
            result.duplicateKeys++;
            result.manualReview++;
            return;
        }
        try {
            long size = Files.size(path);
            String hash = sha256(path);
            String contentType = contentType(path, key.getMediaType());
            MediaAsset asset = new MediaAsset();
            asset.setMediaType(key.getMediaType());
            asset.setStorageName(key.getStorageName());
            asset.setUrlFileName(key.getUrlFileName());
            asset.setOriginalName(key.getUrlFileName());
            asset.setContentType(contentType);
            asset.setSizeBytes(size);
            asset.setSha256(hash);
            result.files.put(key, new PhysicalMedia(path, asset));
        } catch (IOException error) {
            result.hashFailures++;
            result.manualReview++;
            result.failedKeys.add(key);
            LOGGER.error(
                    "[MediaBackfillServiceImpl#scanFile] 计算历史媒体元数据失败，path={}",
                    path,
                    error
            );
        }
    }

    private ManagedMediaKey parsePhysicalKey(String fileName, Set<MediaType> allowedTypes) {
        if (fileName == null) {
            return null;
        }
        if (fileName.startsWith("avatar_")) {
            return allowedTypes.contains(MediaType.AVATAR)
                    ? safeKey(MediaType.AVATAR, fileName.substring("avatar_".length()))
                    : null;
        }
        if (fileName.startsWith("image_")) {
            return allowedTypes.contains(MediaType.ARTICLE_IMAGE)
                    ? safeKey(MediaType.ARTICLE_IMAGE, fileName.substring("image_".length()))
                    : null;
        }
        if (fileName.startsWith("file_")) {
            return allowedTypes.contains(MediaType.ATTACHMENT)
                    ? safeKey(MediaType.ATTACHMENT, fileName.substring("file_".length()))
                    : null;
        }
        return null;
    }

    private ManagedMediaKey safeKey(MediaType type, String urlFileName) {
        try {
            return new ManagedMediaKey(type, urlFileName);
        } catch (IllegalArgumentException error) {
            return null;
        }
    }

    private String contentType(Path path, MediaType type) {
        String fileName = path.getFileName().toString();
        String detected = null;
        try {
            detected = Files.probeContentType(path);
        } catch (IOException error) {
            LOGGER.warn(
                    "[MediaBackfillServiceImpl#contentType] 探测历史媒体 MIME 失败，fileName={}",
                    fileName,
                    error
            );
        }
        if (detected != null && !detected.trim().isEmpty()) {
            return detected;
        }
        if (type == MediaType.AVATAR || type == MediaType.ARTICLE_IMAGE) {
            String imageType = UploadPolicy.imageContentType(fileName);
            if (imageType != null) {
                return imageType;
            }
        }
        return type == MediaType.ATTACHMENT ? "application/octet-stream" : null;
    }

    private String sha256(Path path) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream input = Files.newInputStream(path)) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = input.read(buffer)) >= 0) {
                    if (read > 0) {
                        digest.update(buffer, 0, read);
                    }
                }
            }
            return hex(digest.digest());
        } catch (NoSuchAlgorithmException error) {
            throw new IOException("JVM 不支持 SHA-256", error);
        }
    }

    private String hex(byte[] bytes) {
        StringBuilder result = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            result.append(Character.forDigit((value >>> 4) & 0x0f, 16));
            result.append(Character.forDigit(value & 0x0f, 16));
        }
        return result.toString();
    }

    private void classify(
            ScanResult scan,
            ReferenceIndex references,
            BackfillReport.Builder report
    ) {
        int active = 0;
        int protectedAssets = 0;
        for (ManagedMediaKey key : scan.files.keySet()) {
            if (references.allReferences.containsKey(key)) {
                active++;
            } else {
                protectedAssets++;
            }
        }
        int missing = 0;
        for (ManagedMediaKey key : references.allReferences.keySet()) {
            if (!scan.files.containsKey(key) && !scan.failedKeys.contains(key)) {
                missing++;
            }
        }
        report.activeAssets(active)
                .protectedAssets(protectedAssets)
                .missingBinary(missing);
    }

    private void apply(ScanResult scan, ReferenceIndex references) {
        Set<ManagedMediaKey> allKeys = new LinkedHashSet<>();
        allKeys.addAll(scan.files.keySet());
        allKeys.addAll(references.allReferences.keySet());
        if (allKeys.isEmpty()) {
            return;
        }
        if (!Collections.disjoint(scan.failedKeys, references.allReferences.keySet())) {
            throw new IllegalStateException(
                    "存在无法读取且被历史数据引用的媒体文件，已停止 apply，请先人工复核："
                            + scan.failedKeys
            );
        }

        try {
            transactionService.applyBackfill(
                    allKeys,
                    existingAssets -> buildWritePlan(allKeys, existingAssets, scan, references),
                    references.avatarByUser,
                    references.articleReferences
            );
        } catch (RuntimeException error) {
            LOGGER.error(
                    "[MediaBackfillServiceImpl#apply] 历史媒体回填事务失败，assetKeyCount={}，at={}",
                    allKeys.size(),
                    clock.instant(),
                    error
            );
            throw error;
        }
    }

    private MediaBackfillTransactionService.BackfillWritePlan buildWritePlan(
            Set<ManagedMediaKey> allKeys,
            Map<ManagedMediaKey, MediaAsset> existingAssets,
            ScanResult scan,
            ReferenceIndex references
    ) {
        Map<ManagedMediaKey, MediaAsset> resolved = new LinkedHashMap<>(existingAssets);
        List<MediaAsset> assetsToInsert = new ArrayList<>();
        List<MediaBackfillTransactionService.BackfillAssetUpdate> assetsToUpdate = new ArrayList<>();
        for (ManagedMediaKey key : sortedKeys(allKeys)) {
            MediaAsset existing = resolved.get(key);
            if (existing == null) {
                MediaAsset asset = newAssetForBackfill(key, scan, references);
                assetsToInsert.add(asset);
                resolved.put(key, asset);
            } else {
                MediaBackfillTransactionService.BackfillAssetUpdate update = planExistingAsset(
                        key,
                        existing,
                        scan,
                        references
                );
                if (update != null) {
                    assetsToUpdate.add(update);
                }
            }
        }
        return new MediaBackfillTransactionService.BackfillWritePlan(
                resolved,
                assetsToInsert,
                assetsToUpdate
        );
    }

    private MediaBackfillTransactionService.BackfillAssetUpdate planExistingAsset(
            ManagedMediaKey key,
            MediaAsset existing,
            ScanResult scan,
            ReferenceIndex references
    ) {
        if (existing.getStatus() == null) {
            throw manualReviewFailure("已有媒体资产没有状态，media=" + key);
        }
        PhysicalMedia physical = scan.files.get(key);
        boolean referenced = references.allReferences.containsKey(key);
        if (physical != null && !key.getStorageName().equals(existing.getStorageName())) {
            throw manualReviewFailure("已有媒体 storage_name 与物理文件不一致，media=" + key);
        }
        switch (existing.getStatus()) {
            case MISSING_BINARY:
                if (physical == null) {
                    return null;
                }
                return new MediaBackfillTransactionService.BackfillAssetUpdate(
                        existing,
                        desiredFromExisting(physical, existing, referenced
                                ? MediaStatus.ACTIVE
                                : MediaStatus.LEGACY_PROTECTED),
                        MediaStatus.MISSING_BINARY,
                        false
                );
            case LEGACY_PROTECTED:
                if (physical == null || !hasMissingMetadata(existing)) {
                    return null;
                }
                return new MediaBackfillTransactionService.BackfillAssetUpdate(
                        existing,
                        desiredFromExisting(physical, existing, MediaStatus.LEGACY_PROTECTED),
                        MediaStatus.LEGACY_PROTECTED,
                        true
                );
            case ACTIVE:
                if (physical == null) {
                    throw manualReviewFailure("ACTIVE 媒体缺少物理文件，media=" + key);
                }
                ensureNoMetadataConflict(key, existing, physical.asset);
                if (!hasMissingMetadata(existing)) {
                    return null;
                }
                return new MediaBackfillTransactionService.BackfillAssetUpdate(
                        existing,
                        desiredFromExisting(physical, existing, MediaStatus.ACTIVE),
                        MediaStatus.ACTIVE,
                        true
                );
            case DELETED:
                throw manualReviewFailure("DELETED 媒体重新出现文件或引用，media=" + key);
            case DELETING:
            case DELETE_FAILED:
            case DELETE_PENDING:
                if (referenced) {
                    throw manualReviewFailure(
                            "媒体正在清理期间出现历史引用，media=" + key
                                    + "，status=" + existing.getStatus()
                    );
                }
                return null;
            case TEMP:
                if (physical == null || !referenced) {
                    return null;
                }
                return new MediaBackfillTransactionService.BackfillAssetUpdate(
                        existing,
                        desiredFromExisting(physical, existing, MediaStatus.ACTIVE),
                        MediaStatus.TEMP,
                        false
                );
            default:
                throw manualReviewFailure("未知媒体状态，media=" + key);
        }
    }

    private MediaAsset desiredFromPhysical(PhysicalMedia physical, MediaStatus status) {
        MediaAsset desired = new MediaAsset();
        desired.setId(physical.asset.getId());
        desired.setMediaType(physical.asset.getMediaType());
        desired.setStorageName(physical.asset.getStorageName());
        desired.setUrlFileName(physical.asset.getUrlFileName());
        desired.setOriginalName(physical.asset.getOriginalName());
        desired.setContentType(physical.asset.getContentType());
        desired.setSizeBytes(physical.asset.getSizeBytes());
        desired.setSha256(physical.asset.getSha256());
        desired.setStatus(status);
        return desired;
    }

    private MediaAsset desiredFromExisting(
            PhysicalMedia physical,
            MediaAsset existing,
            MediaStatus status
    ) {
        MediaAsset desired = desiredFromPhysical(physical, status);
        desired.setId(existing.getId());
        return desired;
    }

    private boolean hasMissingMetadata(MediaAsset asset) {
        return asset.getOriginalName() == null
                || asset.getContentType() == null
                || asset.getSizeBytes() == null
                || asset.getSha256() == null;
    }

    private void ensureNoMetadataConflict(
            ManagedMediaKey key,
            MediaAsset existing,
            MediaAsset scanned
    ) {
        if (differs(existing.getContentType(), scanned.getContentType())
                || differs(existing.getSizeBytes(), scanned.getSizeBytes())
                || differs(existing.getSha256(), scanned.getSha256())) {
            throw manualReviewFailure("ACTIVE 媒体元数据与物理文件冲突，media=" + key);
        }
    }

    private boolean differs(Object existing, Object scanned) {
        return existing != null && scanned != null && !existing.equals(scanned);
    }

    private IllegalStateException manualReviewFailure(String message) {
        LOGGER.error("[MediaBackfillServiceImpl#planExistingAsset] {}，已停止 apply", message);
        return new IllegalStateException(message);
    }

    private MediaAsset newAssetForBackfill(
            ManagedMediaKey key,
            ScanResult scan,
            ReferenceIndex references
    ) {
        PhysicalMedia physical = scan.files.get(key);
        if (physical != null) {
            MediaAsset asset = physical.asset;
            asset.setStatus(references.allReferences.containsKey(key)
                    ? MediaStatus.ACTIVE
                    : MediaStatus.LEGACY_PROTECTED);
            return asset;
        }
        MediaAsset missing = new MediaAsset();
        missing.setMediaType(key.getMediaType());
        missing.setStorageName(key.getStorageName());
        missing.setUrlFileName(key.getUrlFileName());
        missing.setOriginalName(key.getUrlFileName());
        missing.setStatus(MediaStatus.MISSING_BINARY);
        return missing;
    }

    private List<ManagedMediaKey> sortedKeys(Set<ManagedMediaKey> keys) {
        List<ManagedMediaKey> sorted = new ArrayList<>(keys);
        sorted.sort(Comparator.comparing(ManagedMediaKey::toString));
        return sorted;
    }

    private Path resolveStorageRoot() throws IOException {
        Path root = configuredStorageRoot == null
                ? StorageRootResolver.resolve()
                : configuredStorageRoot;
        return StorageRootResolver.requireExistingReadableRoot(root);
    }

    private static final class ReferenceIndex {
        private final Map<ManagedMediaKey, Set<MediaReferenceType>> allReferences =
                new LinkedHashMap<>();
        private final Map<Integer, ManagedMediaKey> avatarByUser = new LinkedHashMap<>();
        private final Map<Integer, Map<ManagedMediaKey, Set<MediaReferenceType>>> articleReferences =
                new LinkedHashMap<>();
        private int manualReview;

        private void addAvatar(int userId, ManagedMediaKey key) {
            avatarByUser.put(userId, key);
            allReferences.computeIfAbsent(key, ignored -> new LinkedHashSet<>())
                    .add(MediaReferenceType.USER_AVATAR);
        }

        private void addArticle(
                int articleId,
                Map<ManagedMediaKey, Set<MediaReferenceType>> references
        ) {
            Map<ManagedMediaKey, Set<MediaReferenceType>> safe = new LinkedHashMap<>();
            if (references != null) {
                for (Map.Entry<ManagedMediaKey, Set<MediaReferenceType>> entry
                        : references.entrySet()) {
                    Set<MediaReferenceType> allowed = new LinkedHashSet<>();
                    for (MediaReferenceType type : entry.getValue()) {
                        if (type == MediaReferenceType.ARTICLE_COVER
                                && entry.getKey().getMediaType() != MediaType.ARTICLE_IMAGE) {
                            manualReview++;
                            continue;
                        }
                        allowed.add(type);
                    }
                    if (!allowed.isEmpty()) {
                        safe.put(entry.getKey(), allowed);
                    }
                }
            }
            articleReferences.put(articleId, safe);
            for (Map.Entry<ManagedMediaKey, Set<MediaReferenceType>> entry : safe.entrySet()) {
                allReferences.computeIfAbsent(entry.getKey(), ignored -> new LinkedHashSet<>())
                        .addAll(entry.getValue());
            }
        }

        private int referenceCount() {
            int count = avatarByUser.size();
            for (Map<ManagedMediaKey, Set<MediaReferenceType>> article : articleReferences.values()) {
                for (Set<MediaReferenceType> types : article.values()) {
                    count += types.size();
                }
            }
            return count;
        }
    }

    private static final class ScanResult {
        private final Map<ManagedMediaKey, PhysicalMedia> files = new LinkedHashMap<>();
        private final Set<ManagedMediaKey> failedKeys = new LinkedHashSet<>();
        private int filesScanned;
        private int manualReview;
        private int duplicateKeys;
        private int hashFailures;
    }

    private static final class PhysicalMedia {
        private final Path path;
        private final MediaAsset asset;

        private PhysicalMedia(Path path, MediaAsset asset) {
            this.path = path;
            this.asset = asset;
        }
    }
}
