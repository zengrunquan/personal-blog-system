package com.blog.media;

import com.blog.api.upload.UploadStorage;
import com.blog.mapper.MediaMapper;
import com.blog.mapper.UserMapper;
import com.blog.media.model.MediaAsset;
import com.blog.media.model.MediaStatus;
import com.blog.media.model.MediaType;
import com.blog.media.model.StoredMedia;
import com.blog.media.service.MediaReferenceService;
import com.blog.media.service.MediaUploadService;
import com.blog.media.service.MediaUploadServiceImpl;
import com.blog.media.service.MediaUploadTransactionServiceImpl;
import com.blog.media.storage.MediaFileStore;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 媒体上传服务测试（覆盖 MultipartFile 单文件、头像替换与多文件批量上传及失败补偿）。
 */
public class MediaUploadServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-01T00:00:00Z");

    @Test
    public void articleUploadShouldPersistTempAssetWithRetention() throws Exception {
        MediaFileStoreStub files = new MediaFileStoreStub();
        MediaMapper mediaMapper = mock(MediaMapper.class);
        UserMapper userMapper = mock(UserMapper.class);
        MediaReferenceService referenceService = mock(MediaReferenceService.class);
        files.queued.add(stored(MediaType.ARTICLE_IMAGE, "image-a.png", "image_image-a.png"));
        when(mediaMapper.insertAsset(any(MediaAsset.class))).thenAnswer(invocation -> {
            MediaAsset asset = invocation.getArgument(0);
            asset.setId(11L);
            return 1;
        });

        MediaUploadService service = createService(files, mediaMapper, userMapper, referenceService);
        MockMultipartFile file = new MockMultipartFile("file", "a.png", "image/png", new byte[]{1, 2, 3});

        UploadStorage.UploadResult result = service.upload(file, MediaType.ARTICLE_IMAGE, 7, "");

        assertEquals("image_image-a.png", result.storedName);
        assertEquals("/uploads/images/image-a.png", result.url);
        ArgumentCaptor<MediaAsset> asset = ArgumentCaptor.forClass(MediaAsset.class);
        verify(mediaMapper).insertAsset(asset.capture());
        assertEquals(MediaStatus.TEMP, asset.getValue().getStatus());
        assertEquals(NOW.plusSeconds(24 * 60 * 60), asset.getValue().getDeleteAfter());
        assertEquals(Integer.valueOf(7), asset.getValue().getUploadedBy());
    }

    @Test
    public void metadataFailureShouldCompensatePhysicalFile() {
        MediaFileStoreStub files = new MediaFileStoreStub();
        MediaMapper mediaMapper = mock(MediaMapper.class);
        files.queued.add(stored(MediaType.ATTACHMENT, "report.pdf", "file_report.pdf"));
        doThrow(new DataIntegrityViolationException("media insert failed"))
                .when(mediaMapper).insertAsset(any(MediaAsset.class));

        MediaUploadService service = createService(
                files, mediaMapper, mock(UserMapper.class), mock(MediaReferenceService.class)
        );
        MockMultipartFile file = new MockMultipartFile("file", "report.pdf", "application/pdf", new byte[]{1});

        IOException error = assertThrows(
                IOException.class,
                () -> service.upload(file, MediaType.ATTACHMENT, 7, "")
        );
        assertTrue(error.getMessage().contains("媒体元数据写入失败"));
        assertEquals(List.of("file_report.pdf"), files.deletedNames);
    }

    @Test
    public void avatarReplacementShouldWriteAssetUserAndReferenceInOneTransaction() throws Exception {
        MediaFileStoreStub files = new MediaFileStoreStub();
        MediaMapper mediaMapper = mock(MediaMapper.class);
        UserMapper userMapper = mock(UserMapper.class);
        MediaReferenceService referenceService = mock(MediaReferenceService.class);
        files.queued.add(stored(MediaType.AVATAR, "avatar-a.png", "avatar_avatar-a.png"));
        when(mediaMapper.insertAsset(any(MediaAsset.class))).thenAnswer(invocation -> {
            MediaAsset asset = invocation.getArgument(0);
            asset.setId(21L);
            return 1;
        });
        when(userMapper.updateAvatar(3, "/uploads/avatars/avatar-a.png")).thenReturn(1);

        MediaUploadService service = createService(files, mediaMapper, userMapper, referenceService);
        MockMultipartFile file = new MockMultipartFile("file", "avatar.png", "image/png", new byte[]{1, 2});

        UploadStorage.UploadResult result = service.replaceAvatar(file, 3, "");

        assertEquals("/uploads/avatars/avatar-a.png", result.url);
        ArgumentCaptor<MediaAsset> asset = ArgumentCaptor.forClass(MediaAsset.class);
        verify(mediaMapper).insertAsset(asset.capture());
        assertEquals(MediaStatus.ACTIVE, asset.getValue().getStatus());
        assertNull(asset.getValue().getDeleteAfter());
        InOrder order = inOrder(mediaMapper, userMapper, referenceService);
        order.verify(mediaMapper).insertAsset(any(MediaAsset.class));
        order.verify(userMapper).updateAvatar(3, "/uploads/avatars/avatar-a.png");
        order.verify(referenceService).replaceAvatarReference(3, 21L);
    }

    @Test
    public void avatarDatabaseFailureShouldCompensateNewFile() {
        MediaFileStoreStub files = new MediaFileStoreStub();
        MediaMapper mediaMapper = mock(MediaMapper.class);
        files.queued.add(stored(MediaType.AVATAR, "avatar-b.png", "avatar_avatar-b.png"));
        doThrow(new DataIntegrityViolationException("avatar metadata failed"))
                .when(mediaMapper).insertAsset(any(MediaAsset.class));

        MediaUploadService service = createService(
                files, mediaMapper, mock(UserMapper.class), mock(MediaReferenceService.class)
        );
        MockMultipartFile file = new MockMultipartFile("file", "avatar.png", "image/png", new byte[]{1});

        assertThrows(IOException.class, () -> service.replaceAvatar(file, 3, ""));
        assertEquals(List.of("avatar_avatar-b.png"), files.deletedNames);
    }

    @Test
    public void batchUploadShouldPersistAllFilesAndCompensateAllOnDatabaseFailure() throws Exception {
        MediaFileStoreStub files = new MediaFileStoreStub();
        MediaMapper mediaMapper = mock(MediaMapper.class);
        files.queued.add(stored(MediaType.ATTACHMENT, "doc-1.pdf", "file_doc-1.pdf"));
        files.queued.add(stored(MediaType.ATTACHMENT, "doc-2.pdf", "file_doc-2.pdf"));
        long[] nextId = {101L};
        when(mediaMapper.insertAsset(any(MediaAsset.class))).thenAnswer(invocation -> {
            MediaAsset asset = invocation.getArgument(0);
            asset.setId(nextId[0]++);
            return 1;
        });

        MediaUploadService service = createService(
                files, mediaMapper, mock(UserMapper.class), mock(MediaReferenceService.class)
        );
        MultipartFile[] batch = {
                new MockMultipartFile("files", "1.pdf", "application/pdf", new byte[]{1, 2}),
                new MockMultipartFile("files", "2.pdf", "application/pdf", new byte[]{3, 4})
        };

        List<UploadStorage.UploadResult> results = service.uploadBatch(batch, MediaType.ATTACHMENT, 9, "");

        assertEquals(2, results.size());
        assertEquals("/api/files/doc-1.pdf/download", results.get(0).url);
        assertEquals("/api/files/doc-2.pdf/download", results.get(1).url);
        verify(mediaMapper, times(2)).insertAsset(any(MediaAsset.class));

        // 失败补偿场景：第二条元数据入库失败时，两个已落盘文件均须补偿删除
        MediaFileStoreStub failFiles = new MediaFileStoreStub();
        failFiles.queued.add(stored(MediaType.ARTICLE_IMAGE, "img-1.png", "image_img-1.png"));
        failFiles.queued.add(stored(MediaType.ARTICLE_IMAGE, "img-2.png", "image_img-2.png"));
        MediaMapper failingMapper = mock(MediaMapper.class);
        when(failingMapper.insertAsset(any(MediaAsset.class)))
                .thenAnswer(invocation -> {
                    ((MediaAsset) invocation.getArgument(0)).setId(201L);
                    return 1;
                })
                .thenThrow(new DataIntegrityViolationException("second asset insert failed"));
        MediaUploadService failingService = createService(
                failFiles, failingMapper, mock(UserMapper.class), mock(MediaReferenceService.class)
        );
        MultipartFile[] imgBatch = {
                new MockMultipartFile("files", "1.png", "image/png", new byte[]{1}),
                new MockMultipartFile("files", "2.png", "image/png", new byte[]{2})
        };

        assertThrows(
                IOException.class,
                () -> failingService.uploadBatch(imgBatch, MediaType.ARTICLE_IMAGE, 9, "")
        );
        assertEquals(List.of("image_img-1.png", "image_img-2.png"), failFiles.deletedNames);
    }

    @Test
    public void batchUploadShouldValidateAllFilesBeforeWritingAnyDiskFile() {
        MediaFileStoreStub files = new MediaFileStoreStub();
        MediaMapper mediaMapper = mock(MediaMapper.class);
        MediaUploadService service = createService(
                files, mediaMapper, mock(UserMapper.class), mock(MediaReferenceService.class)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> service.uploadBatch(new MultipartFile[0], MediaType.ARTICLE_IMAGE, 7, "")
        );

        MultipartFile[] invalidSecond = {
                new MockMultipartFile("files", "ok.png", "image/png", new byte[]{1}),
                new MockMultipartFile("files", "bad.txt", "text/plain", new byte[]{2})
        };
        assertThrows(
                IllegalArgumentException.class,
                () -> service.uploadBatch(invalidSecond, MediaType.ARTICLE_IMAGE, 7, "")
        );
        assertEquals(0, files.storeCalls);
        verifyNoInteractions(mediaMapper);
    }

    private MediaUploadService createService(
            MediaFileStore files,
            MediaMapper mediaMapper,
            UserMapper userMapper,
            MediaReferenceService referenceService
    ) {
        return new MediaUploadServiceImpl(
                files,
                new MediaUploadTransactionServiceImpl(mediaMapper, userMapper, referenceService),
                Clock.fixed(NOW, ZoneOffset.UTC)
        );
    }

    private StoredMedia stored(MediaType type, String urlName, String storageName) {
        return new StoredMedia(
                type,
                storageName,
                urlName,
                "original-name",
                "application/octet-stream",
                12L,
                "hash",
                Paths.get("target", storageName)
        );
    }

    private static final class MediaFileStoreStub implements MediaFileStore {
        private final List<StoredMedia> queued = new ArrayList<>();
        private final List<String> deletedNames = new ArrayList<>();
        private int storeCalls;

        @Override
        public StoredMedia store(MultipartFile file, MediaType type) {
            storeCalls++;
            return queued.remove(0);
        }

        @Override
        public Path resolve(MediaAsset asset) {
            return asset == null ? null : Paths.get("target", asset.getStorageName());
        }

        @Override
        public boolean deleteIfExists(MediaAsset asset) {
            if (asset != null) {
                deletedNames.add(asset.getStorageName());
            }
            return true;
        }
    }
}
