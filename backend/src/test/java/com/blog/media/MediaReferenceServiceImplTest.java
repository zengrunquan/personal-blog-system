package com.blog.media;

import com.blog.mapper.MediaMapper;
import com.blog.media.model.ManagedMediaKey;
import com.blog.media.model.MediaAsset;
import com.blog.media.model.MediaReference;
import com.blog.media.model.MediaReferenceType;
import com.blog.media.model.MediaStatus;
import com.blog.media.model.MediaType;
import com.blog.media.service.MediaReferenceServiceImpl;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 媒体引用同步服务测试（覆盖 10.12 URL 规范化/伪路径拒绝与 10.13 禁止激活删除态资产）。
 */
public class MediaReferenceServiceImplTest {

    @Test
    public void shouldSynchronizeAvatarUsedInArticleContent() {
        MediaMapper mediaMapper = mock(MediaMapper.class);
        MediaAsset avatar = asset(42L, MediaType.AVATAR, "avatar-a.png", MediaStatus.ACTIVE);
        when(mediaMapper.selectByKeysForUpdate(
                Collections.singletonList(new ManagedMediaKey(MediaType.AVATAR, "avatar-a.png"))
        )).thenReturn(Collections.singletonList(avatar));

        new MediaReferenceServiceImpl(mediaMapper).syncArticleReferences(
                9,
                "<img src=\"/uploads/avatars/avatar-a.png?v=1\">",
                null
        );

        verify(mediaMapper).deleteArticleReferencesByArticleId(9);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<MediaReference>> refCaptor = ArgumentCaptor.forClass(List.class);
        verify(mediaMapper).batchInsertReferences(refCaptor.capture());
        assertEquals(1, refCaptor.getValue().size());
        assertEquals(Long.valueOf(42L), refCaptor.getValue().get(0).getMediaId());
        assertEquals(MediaReferenceType.ARTICLE_CONTENT, refCaptor.getValue().get(0).getReferenceType());
        verify(mediaMapper, never()).activateAssetIfAllowed(any());
    }

    @Test
    public void shouldActivateTempAndDeletePendingAssetReferencedWithQueryAndFragment() {
        MediaMapper mediaMapper = mock(MediaMapper.class);
        MediaAsset tempImg = asset(55L, MediaType.ARTICLE_IMAGE, "img-q.png", MediaStatus.TEMP);
        when(mediaMapper.selectByKeysForUpdate(
                Collections.singletonList(new ManagedMediaKey(MediaType.ARTICLE_IMAGE, "img-q.png"))
        )).thenReturn(Collections.singletonList(tempImg));
        when(mediaMapper.activateAssetIfAllowed(55L)).thenReturn(1);

        new MediaReferenceServiceImpl(mediaMapper).syncArticleReferences(
                10,
                "<p><img src=\"/uploads/images/img-q.png?cache=1#preview\"></p>",
                "/uploads/images/img-q.png?cover=1"
        );

        verify(mediaMapper).activateAssetIfAllowed(55L);
    }

    @Test
    public void shouldRejectInvalidLocalManagedUrlInContentBeforeTouchingDatabaseFor1012() {
        MediaMapper mediaMapper = mock(MediaMapper.class);

        assertThrows(
                IllegalArgumentException.class,
                () -> new MediaReferenceServiceImpl(mediaMapper).syncArticleReferences(
                        9,
                        "<p><img src=\"/uploads/images/bad%20name.png\"></p>",
                        null
                )
        );
        verifyNoInteractions(mediaMapper);
    }

    @Test
    public void shouldRejectAvatarAsArticleCoverBeforeChangingReferences() {
        MediaMapper mediaMapper = mock(MediaMapper.class);

        assertThrows(
                IllegalArgumentException.class,
                () -> new MediaReferenceServiceImpl(mediaMapper).syncArticleReferences(
                        9,
                        "<p>正文</p>",
                        "/uploads/avatars/avatar-a.png"
                )
        );
        verifyNoInteractions(mediaMapper);
    }

    @Test
    public void shouldPermanentlyRejectDeletingDeleteFailedAndDeletedAssetsFor1013() {
        MediaStatus[] forbiddenStatuses = {
                MediaStatus.DELETING,
                MediaStatus.DELETE_FAILED,
                MediaStatus.DELETED
        };
        for (MediaStatus forbidden : forbiddenStatuses) {
            MediaMapper mediaMapper = mock(MediaMapper.class);
            MediaAsset asset = asset(77L, MediaType.ARTICLE_IMAGE, "quarantined.png", forbidden);
            when(mediaMapper.selectByKeysForUpdate(
                    Collections.singletonList(new ManagedMediaKey(MediaType.ARTICLE_IMAGE, "quarantined.png"))
            )).thenReturn(Collections.singletonList(asset));

            assertThrows(
                    "状态 " + forbidden + " 必须永久禁止重新引用",
                    IllegalStateException.class,
                    () -> new MediaReferenceServiceImpl(mediaMapper).syncArticleReferences(
                            11,
                            "<img src=\"/uploads/images/quarantined.png\">",
                            null
                    )
            );
            verify(mediaMapper, never()).batchInsertReferences(any());
            verify(mediaMapper, never()).activateAssetIfAllowed(any());
        }
    }

    @Test
    public void replaceAvatarReferenceShouldRejectDeleteFailedAndNonAvatarAssets() {
        MediaMapper mediaMapper = mock(MediaMapper.class);
        MediaAsset quarantined = asset(81L, MediaType.AVATAR, "a.png", MediaStatus.DELETE_FAILED);
        when(mediaMapper.selectByIdForUpdate(81L)).thenReturn(quarantined);

        assertThrows(
                IllegalStateException.class,
                () -> new MediaReferenceServiceImpl(mediaMapper).replaceAvatarReference(3, 81L)
        );
        verify(mediaMapper, never()).insertReference(any());

        MediaAsset wrongType = asset(82L, MediaType.ARTICLE_IMAGE, "b.png", MediaStatus.ACTIVE);
        when(mediaMapper.selectByIdForUpdate(82L)).thenReturn(wrongType);
        assertThrows(
                IllegalArgumentException.class,
                () -> new MediaReferenceServiceImpl(mediaMapper).replaceAvatarReference(3, 82L)
        );
    }

    private MediaAsset asset(Long id, MediaType type, String urlFileName, MediaStatus status) {
        MediaAsset asset = new MediaAsset();
        asset.setId(id);
        asset.setMediaType(type);
        asset.setStorageName(type.getStoragePrefix() + urlFileName);
        asset.setUrlFileName(urlFileName);
        asset.setStatus(status);
        return asset;
    }
}
