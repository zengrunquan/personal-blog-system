package com.blog.api;

import com.blog.api.upload.UploadStorage;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * 上传目录解析与附件路径安全边界测试。
 */
public class UploadStorageTest {

    @Rule
    public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void configuredStorageDirectoryShouldBeCreatedAutomatically() throws Exception {
        Path configured = temporaryFolder.getRoot().toPath().resolve("nested/docs/uploads");

        Path actual = withStorageDirectory(configured, UploadStorage::storageDirectory);

        assertEquals(configured.toAbsolutePath().normalize(), actual);
        assertTrue("配置的上传目录不存在时必须自动创建", Files.isDirectory(actual));
        assertTrue("图片子目录不存在时必须自动创建", Files.isDirectory(actual.resolve("image")));
        assertTrue("附件子目录不存在时必须自动创建", Files.isDirectory(actual.resolve("file")));
    }

    @Test
    public void attachmentPathResolutionShouldNormalizePrefixWithOrWithoutExplicitRoot() throws Exception {
        Path configured = temporaryFolder.getRoot().toPath().resolve("docs/uploads");
        String urlFileName = "12345678-1234-1234-1234-123456789abc.pdf";
        Path expected = configured.resolve("file").resolve("file_" + urlFileName).toAbsolutePath().normalize();

        assertEquals(expected, UploadStorage.resolveAttachmentFile(configured, urlFileName));
        assertEquals(expected, UploadStorage.resolveAttachmentFile(configured, "file_" + urlFileName));
        assertEquals(expected, withStorageDirectory(
                configured,
                () -> UploadStorage.resolveAttachmentFile(urlFileName)
        ));
    }

    @Test
    public void existingRegularFileShouldBeReportedAsInvalidStorageDirectory() throws Exception {
        Path configured = temporaryFolder.newFile("uploads").toPath();

        Exception error = assertThrows(
                java.io.IOException.class,
                () -> withStorageDirectory(configured, UploadStorage::storageDirectory)
        );

        assertTrue(error.getMessage().contains("不是目录"));
        assertTrue(error.getMessage().contains(configured.toString()));
    }

    @Test
    public void regularFileOccupyingImageDirectoryShouldBeReportedClearly() throws Exception {
        Path configured = temporaryFolder.newFolder("uploads-with-invalid-image").toPath();
        Path invalidImageDirectory = Files.createFile(configured.resolve("image"));

        Exception error = assertThrows(
                java.io.IOException.class,
                () -> withStorageDirectory(configured, UploadStorage::storageDirectory)
        );

        assertTrue(error.getMessage().contains("不是目录"));
        assertTrue(error.getMessage().contains(invalidImageDirectory.toString()));
    }

    @Test
    public void invalidConfiguredPathShouldBeReportedAsStorageConfigurationError() {
        Exception error = assertThrows(
                java.io.IOException.class,
                () -> withStorageDirectory(Path.of("."), () -> {
                    System.setProperty(UploadStorage.STORAGE_DIRECTORY_PROPERTY, "invalid\u0000path");
                    return UploadStorage.storageDirectory();
                })
        );

        assertTrue(error.getMessage().contains("路径无效"));
    }

    @Test
    public void attachmentUrlFileNameWithHeaderControlCharactersShouldBeRejected() throws Exception {
        Path configured = temporaryFolder.getRoot().toPath().resolve("docs/uploads");

        IllegalArgumentException controlCharacterError = assertThrows(
                IllegalArgumentException.class,
                () -> withStorageDirectory(
                        configured,
                        () -> UploadStorage.resolveAttachmentFile("safe.pdf\r\nX-Test")
                )
        );
        IllegalArgumentException quoteError = assertThrows(
                IllegalArgumentException.class,
                () -> withStorageDirectory(
                        configured,
                        () -> UploadStorage.resolveAttachmentFile("\"quoted.pdf\"")
                )
        );
        IllegalArgumentException traversalError = assertThrows(
                IllegalArgumentException.class,
                () -> UploadStorage.resolveAttachmentFile(configured, "../secret.pdf")
        );

        assertTrue("控制字符必须由业务校验拒绝，不能依赖操作系统路径规则",
                !(controlCharacterError instanceof InvalidPathException));
        assertTrue("引号必须由业务校验拒绝，不能依赖操作系统路径规则",
                !(quoteError instanceof InvalidPathException));
        assertTrue("路径穿越必须由业务校验拒绝",
                !(traversalError instanceof InvalidPathException));
    }

    private <T> T withStorageDirectory(Path directory, CheckedSupplier<T> action) throws Exception {
        String previous = System.getProperty(UploadStorage.STORAGE_DIRECTORY_PROPERTY);
        System.setProperty(UploadStorage.STORAGE_DIRECTORY_PROPERTY, directory.toString());
        try {
            return action.get();
        } finally {
            if (previous == null) {
                System.clearProperty(UploadStorage.STORAGE_DIRECTORY_PROPERTY);
            } else {
                System.setProperty(UploadStorage.STORAGE_DIRECTORY_PROPERTY, previous);
            }
        }
    }

    @FunctionalInterface
    private interface CheckedSupplier<T> {
        T get() throws Exception;
    }
}
