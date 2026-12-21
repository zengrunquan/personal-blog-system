package com.blog.media;

import com.blog.media.model.MediaAsset;
import com.blog.media.model.MediaType;
import com.blog.media.model.StoredMedia;
import com.blog.media.storage.LocalMediaFileStore;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 本地媒体文件存储测试（全面基于 Spring MultipartFile 与原子移动落盘安全边界）。
 */
public class LocalMediaFileStoreTest {

    @Rule
    public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void shouldStoreMultipartImageAndAttachmentAtomically() throws Exception {
        Path root = temporaryFolder.newFolder("uploads-mp").toPath();
        LocalMediaFileStore store = new LocalMediaFileStore(root);
        byte[] imageBytes = "png-binary-content".getBytes(StandardCharsets.UTF_8);
        MockMultipartFile imageFile = new MockMultipartFile(
                "file", "封面.png", "image/png", imageBytes
        );

        StoredMedia storedImage = store.store(imageFile, MediaType.ARTICLE_IMAGE);
        assertTrue(storedImage.getStorageName().startsWith("image_"));
        assertEquals("封面.png", storedImage.getOriginalName());
        assertArrayEquals(imageBytes, Files.readAllBytes(storedImage.getPath()));
        try (Stream<Path> files = Files.list(root.resolve("image"))) {
            assertTrue(files.noneMatch(path -> path.getFileName().toString().endsWith(".uploading")));
        }

        byte[] pdfBytes = "%PDF-1.7 sample".getBytes(StandardCharsets.UTF_8);
        MockMultipartFile attachmentFile = new MockMultipartFile(
                "file", "C:\\fakepath\\课程资料.pdf", "application/pdf", pdfBytes
        );
        StoredMedia storedAttachment = store.store(attachmentFile, MediaType.ATTACHMENT);
        assertTrue(storedAttachment.getStorageName().startsWith("file_"));
        assertEquals("课程资料.pdf", storedAttachment.getOriginalName());
        assertArrayEquals(pdfBytes, Files.readAllBytes(storedAttachment.getPath()));
    }

    @Test
    public void shouldRejectInvalidMultipartFileAndCleanTemporaryOnStreamFailure() throws Exception {
        Path root = temporaryFolder.newFolder("uploads-err").toPath();
        LocalMediaFileStore store = new LocalMediaFileStore(root);

        MockMultipartFile empty = new MockMultipartFile("file", "empty.png", "image/png", new byte[0]);
        assertThrows(IllegalArgumentException.class, () -> store.store(empty, MediaType.AVATAR));

        MockMultipartFile badMime = new MockMultipartFile("file", "a.exe", "application/octet-stream", new byte[]{1, 2});
        assertThrows(IllegalArgumentException.class, () -> store.store(badMime, MediaType.ARTICLE_IMAGE));

        MultipartFile failingFile = mock(MultipartFile.class);
        when(failingFile.isEmpty()).thenReturn(false);
        when(failingFile.getContentType()).thenReturn("image/png");
        when(failingFile.getSize()).thenReturn(10L);
        when(failingFile.getOriginalFilename()).thenReturn("broken.png");
        when(failingFile.getInputStream()).thenThrow(new IOException("simulated stream failure"));

        assertThrows(IOException.class, () -> store.store(failingFile, MediaType.ARTICLE_IMAGE));
        try (Stream<Path> files = Files.list(root.resolve("image"))) {
            assertFalse(files.findAny().isPresent());
        }
    }

    @Test
    public void shouldStoreAvatarWithAvatarPrefixAndCleanTempFiles() throws Exception {
        Path root = temporaryFolder.newFolder("uploads-avatar").toPath();
        byte[] content = "avatar-content".getBytes(StandardCharsets.UTF_8);
        LocalMediaFileStore store = new LocalMediaFileStore(root);
        MockMultipartFile avatarFile = new MockMultipartFile("file", "头像.jpg", "image/jpeg", content);

        StoredMedia stored = store.store(avatarFile, MediaType.AVATAR);

        assertTrue(stored.getStorageName().startsWith("avatar_"));
        assertTrue(Files.isRegularFile(root.resolve("image").resolve(stored.getStorageName())));
        assertArrayEquals(content, Files.readAllBytes(stored.getPath()));
        try (Stream<Path> files = Files.list(root.resolve("image"))) {
            assertTrue(files.noneMatch(path -> path.getFileName().toString().endsWith(".uploading")));
        }
    }

    @Test
    public void shouldResolveOnlyTypeDerivedSafeStoragePathAndDeleteIdempotently() throws Exception {
        Path root = temporaryFolder.newFolder("uploads").toPath();
        LocalMediaFileStore store = new LocalMediaFileStore(root);
        byte[] content = "attachment".getBytes(StandardCharsets.UTF_8);
        MockMultipartFile attachmentFile = new MockMultipartFile("file", "file.pdf", "application/pdf", content);
        StoredMedia stored = store.store(attachmentFile, MediaType.ATTACHMENT);
        MediaAsset asset = MediaAsset.from(stored);

        assertTrue(store.resolve(asset).equals(stored.getPath()));
        assertTrue(store.deleteIfExists(asset));
        assertFalse(store.deleteIfExists(asset));

        MediaAsset traversal = new MediaAsset();
        traversal.setMediaType(MediaType.ATTACHMENT);
        traversal.setStorageName("../outside.pdf");
        assertThrows(IllegalArgumentException.class, () -> store.resolve(traversal));
    }
}
