package com.blog.media.service;

import com.blog.api.upload.UploadPolicy;
import com.blog.api.upload.UploadStorage;
import com.blog.media.model.MediaAsset;
import com.blog.media.model.MediaStatus;
import com.blog.media.model.MediaType;
import com.blog.media.model.StoredMedia;
import com.blog.media.storage.MediaFileStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import javax.servlet.http.Part;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 媒体上传应用服务实现；物理文件与数据库元数据事务失败时由同一入口负责补偿删除。
 */
@Service
public class MediaUploadServiceImpl implements MediaUploadService {

    private static final Logger LOGGER = LoggerFactory.getLogger(MediaUploadServiceImpl.class);
    private static final Duration TEMP_RETENTION = Duration.ofHours(24);

    private final MediaFileStore fileStore;
    private final MediaUploadTransactionService uploadTransactionService;
    private final Clock clock;

    @Autowired
    public MediaUploadServiceImpl(
            MediaFileStore fileStore,
            MediaUploadTransactionService uploadTransactionService,
            Clock clock
    ) {
        this.fileStore = Objects.requireNonNull(fileStore, "fileStore 不能为空");
        this.uploadTransactionService = Objects.requireNonNull(
                uploadTransactionService, "uploadTransactionService 不能为空"
        );
        this.clock = Objects.requireNonNull(clock, "clock 不能为空");
    }

    @Override
    public UploadStorage.UploadResult upload(
            MultipartFile file,
            MediaType type,
            Integer userId,
            String contextPath
    ) throws IOException {
        validateGeneralMediaType(type);
        validateUserId(userId);
        StoredMedia stored = fileStore.store(file, type);
        return persistTempAndBuildResult(stored, userId, contextPath);
    }

    @Override
    public List<UploadStorage.UploadResult> uploadBatch(
            MultipartFile[] files,
            MediaType type,
            Integer userId,
            String contextPath
    ) throws IOException {
        validateGeneralMediaType(type);
        validateUserId(userId);
        if (files == null || files.length == 0) {
            throw new IllegalArgumentException("请至少选择一个上传文件");
        }
        if (files.length > MAX_BATCH_FILES) {
            throw new IllegalArgumentException("单次最多批量上传 " + MAX_BATCH_FILES + " 个文件");
        }

        // 前置校验整批文件类型与大小，避免部分落盘后才发现后续文件不合法。
        for (int i = 0; i < files.length; i++) {
            MultipartFile file = files[i];
            if (file == null || file.isEmpty()) {
                throw new IllegalArgumentException("第 " + (i + 1) + " 个上传文件为空");
            }
            if (type == MediaType.ARTICLE_IMAGE) {
                UploadPolicy.validateImage(file.getContentType(), file.getSize());
            } else {
                UploadPolicy.validateAttachment(file.getSize());
            }
        }

        List<StoredMedia> storedList = new ArrayList<>(files.length);
        List<MediaAsset> assets = new ArrayList<>(files.length);
        Instant deleteAfter = clock.instant().plus(TEMP_RETENTION);

        try {
            for (MultipartFile file : files) {
                StoredMedia stored = fileStore.store(file, type);
                MediaAsset asset = MediaAsset.from(stored);
                asset.setUploadedBy(userId);
                asset.setStatus(MediaStatus.TEMP);
                asset.setDeleteAfter(deleteAfter);
                storedList.add(stored);
                assets.add(asset);
            }
        } catch (IOException | RuntimeException storeError) {
            compensateAll(assets, storeError);
            if (storeError instanceof IOException) {
                throw (IOException) storeError;
            }
            throw (RuntimeException) storeError;
        }

        try {
            uploadTransactionService.persistAssets(assets);
        } catch (RuntimeException error) {
            IOException failure = new IOException("批量上传媒体元数据写入失败", error);
            compensateAll(assets, failure);
            LOGGER.error(
                    "[MediaUploadServiceImpl#uploadBatch] 批量上传事务失败，mediaType={}，count={}",
                    type,
                    assets.size(),
                    error
            );
            throw failure;
        }

        List<UploadStorage.UploadResult> results = new ArrayList<>(storedList.size());
        for (StoredMedia stored : storedList) {
            results.add(toUploadResult(stored, contextPath));
        }
        return results;
    }

    @Override
    public UploadStorage.UploadResult replaceAvatar(
            MultipartFile file,
            Integer userId,
            String contextPath
    ) throws IOException {
        validateUserId(userId);
        StoredMedia stored = fileStore.store(file, MediaType.AVATAR);
        return persistAvatarAndBuildResult(stored, userId, contextPath);
    }

    @Override
    @Deprecated
    public UploadStorage.UploadResult upload(
            Part part,
            MediaType type,
            Integer userId,
            String contextPath
    ) throws IOException {
        validateGeneralMediaType(type);
        validateUserId(userId);
        StoredMedia stored = fileStore.store(part, type);
        return persistTempAndBuildResult(stored, userId, contextPath);
    }

    @Override
    @Deprecated
    public UploadStorage.UploadResult replaceAvatar(
            Part part,
            Integer userId,
            String contextPath
    ) throws IOException {
        validateUserId(userId);
        StoredMedia stored = fileStore.store(part, MediaType.AVATAR);
        return persistAvatarAndBuildResult(stored, userId, contextPath);
    }

    private UploadStorage.UploadResult persistTempAndBuildResult(
            StoredMedia stored,
            Integer userId,
            String contextPath
    ) throws IOException {
        MediaAsset asset = MediaAsset.from(stored);
        asset.setUploadedBy(userId);
        asset.setStatus(MediaStatus.TEMP);
        asset.setDeleteAfter(clock.instant().plus(TEMP_RETENTION));

        try {
            uploadTransactionService.persistAsset(asset);
        } catch (RuntimeException error) {
            throw compensateAndWrap(asset, "媒体元数据写入失败", error);
        }
        return toUploadResult(stored, contextPath);
    }

    private UploadStorage.UploadResult persistAvatarAndBuildResult(
            StoredMedia stored,
            Integer userId,
            String contextPath
    ) throws IOException {
        MediaAsset asset = MediaAsset.from(stored);
        asset.setUploadedBy(userId);
        asset.setStatus(MediaStatus.ACTIVE);
        asset.setDeleteAfter(null);
        String avatarUrl = MediaType.AVATAR.buildUrl(contextPath, stored.getUrlFileName());

        try {
            uploadTransactionService.persistAvatarReplacement(asset, userId, avatarUrl);
        } catch (RuntimeException error) {
            throw compensateAndWrap(asset, "头像元数据写入失败", error);
        }
        return new UploadStorage.UploadResult(
                stored.getStorageName(),
                stored.getOriginalName(),
                avatarUrl,
                stored.getContentType(),
                stored.getSizeBytes()
        );
    }

    private UploadStorage.UploadResult toUploadResult(StoredMedia stored, String contextPath) {
        return new UploadStorage.UploadResult(
                stored.getStorageName(),
                stored.getOriginalName(),
                stored.getMediaType().buildUrl(contextPath, stored.getUrlFileName()),
                stored.getContentType(),
                stored.getSizeBytes()
        );
    }

    private IOException compensateAndWrap(MediaAsset asset, String message, RuntimeException error) {
        IOException failure = new IOException(message, error);
        compensateSingle(asset, failure);
        LOGGER.error(
                "[MediaUploadServiceImpl#compensateAndWrap] 上传事务失败，mediaType={}，storageName={}",
                asset.getMediaType(),
                asset.getStorageName(),
                error
        );
        return failure;
    }

    private void compensateAll(List<MediaAsset> assets, Throwable primaryError) {
        for (MediaAsset asset : assets) {
            compensateSingle(asset, primaryError);
        }
    }

    private void compensateSingle(MediaAsset asset, Throwable primaryError) {
        try {
            boolean deleted = fileStore.deleteIfExists(asset);
            if (!deleted) {
                LOGGER.warn(
                        "[MediaUploadServiceImpl#compensateSingle] 补偿删除文件时文件已不存在，storageName={}",
                        asset.getStorageName()
                );
            }
        } catch (Exception compensationError) {
            LOGGER.error(
                    "[MediaUploadServiceImpl#compensateSingle] 补偿删除上传文件失败，mediaType={}，storageName={}",
                    asset.getMediaType(),
                    asset.getStorageName(),
                    compensationError
            );
            if (primaryError != null) {
                primaryError.addSuppressed(compensationError);
            }
        }
    }

    private void validateGeneralMediaType(MediaType type) {
        if (type == null || type == MediaType.AVATAR) {
            throw new IllegalArgumentException("普通上传只支持文章图片或附件");
        }
    }

    private void validateUserId(Integer userId) {
        if (userId == null || userId <= 0) {
            throw new IllegalArgumentException("用户 ID 无效");
        }
    }
}
