package com.blog.api.upload;

import com.blog.media.storage.StorageRootResolver;
import com.blog.util.UploadFileDownloadUtil;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * 上传目录解析、附件安全路径定位与上传结果元数据结构。
 */
public final class UploadStorage {

    public static final String STORAGE_DIRECTORY_PROPERTY =
            StorageRootResolver.STORAGE_DIRECTORY_PROPERTY;
    public static final String STORAGE_DIRECTORY_ENV = StorageRootResolver.STORAGE_DIRECTORY_ENV;
    private static final Pattern SAFE_URL_FILE_NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]*");

    private UploadStorage() {
    }

    /**
     * 解析并确保上传根目录及其 {@code image}/{@code file} 子目录存在且可写。
     *
     * @return 上传根目录路径
     * @throws IOException 目录不可用或无权限
     */
    public static Path storageDirectory() throws IOException {
        return StorageRootResolver.ensureWritableStorageDirectories(
                StorageRootResolver.resolve()
        );
    }

    static Path resolveDefaultStorageDirectory(Path startingDirectory) throws IOException {
        return StorageRootResolver.resolveDefaultStorageDirectory(startingDirectory);
    }

    /**
     * 基于当前环境解析的存储根目录，安全定位受管附件物理文件路径。
     *
     * @param urlFileName URL 中的附件文件名（支持无前缀规范名与历史 {@code file_} 前缀兼容名）
     * @return 校验后的绝对物理文件路径
     * @throws IOException 存储根目录不可用
     */
    public static Path resolveAttachmentFile(String urlFileName) throws IOException {
        validateUrlFileName(urlFileName);
        return resolveAttachmentFile(storageDirectory(), urlFileName);
    }

    /**
     * 基于显式传入的存储根目录，安全定位受管附件物理文件路径（不产生写目录副作用）。
     *
     * @param storageRoot 媒体存储根目录
     * @param urlFileName URL 中的附件文件名
     * @return 校验后的绝对物理文件路径
     */
    public static Path resolveAttachmentFile(Path storageRoot, String urlFileName) {
        Objects.requireNonNull(storageRoot, "存储根目录不能为空");
        validateUrlFileName(urlFileName);
        String storedName = urlFileName.startsWith("file_")
                ? urlFileName
                : "file_" + urlFileName;
        return UploadFileDownloadUtil.resolveDownloadPath(
                storageRoot.toAbsolutePath().normalize().resolve("file"),
                storedName
        );
    }

    private static void validateUrlFileName(String urlFileName) {
        if (urlFileName == null || !SAFE_URL_FILE_NAME.matcher(urlFileName).matches()) {
            throw new IllegalArgumentException("非法附件 URL 文件名");
        }
    }

    /**
     * 媒体上传结果元数据。
     */
    public static final class UploadResult {
        public final String storedName;
        public final String originalName;
        public final String url;
        public final String contentType;
        public final long size;

        public UploadResult(
                String storedName,
                String originalName,
                String url,
                String contentType,
                long size
        ) {
            this.storedName = storedName;
            this.originalName = originalName;
            this.url = url;
            this.contentType = contentType;
            this.size = size;
        }
    }
}
