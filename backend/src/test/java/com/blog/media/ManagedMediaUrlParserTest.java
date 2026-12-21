package com.blog.media;

import com.blog.media.model.ManagedMediaKey;
import com.blog.media.model.MediaType;
import com.blog.media.service.ManagedMediaUrlParser;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * 站内媒体 URL 解析与规范化单元测试（含 10.12 query/fragment 规范化回归）。
 */
public class ManagedMediaUrlParserTest {

    @Test
    public void shouldParsePublicAndPrivateMediaUrlsWithOptionalContextPath() {
        assertEquals(
                new ManagedMediaKey(MediaType.AVATAR, "avatar-id.jpg"),
                ManagedMediaUrlParser.parse("/uploads/avatars/avatar-id.jpg")
        );
        assertEquals(
                new ManagedMediaKey(MediaType.AVATAR, "avatar-id.jpg"),
                ManagedMediaUrlParser.parse("/personal_blog_system_war_exploded/uploads/avatars/avatar-id.jpg")
        );
        assertEquals(
                new ManagedMediaKey(MediaType.AVATAR, "avatar-id.jpg"),
                ManagedMediaUrlParser.parse("/tenant/blog/uploads/avatars/avatar-id.jpg")
        );
        assertEquals(
                new ManagedMediaKey(MediaType.ARTICLE_IMAGE, "image-id.webp"),
                ManagedMediaUrlParser.parse("/uploads/images/image-id.webp")
        );
        assertEquals(
                new ManagedMediaKey(MediaType.ARTICLE_IMAGE, "image-id.webp"),
                ManagedMediaUrlParser.parse("/app/uploads/images/image-id.webp")
        );
        assertEquals(
                new ManagedMediaKey(MediaType.ATTACHMENT, "file-id.pdf"),
                ManagedMediaUrlParser.parse("/api/files/file-id.pdf/download")
        );
        assertEquals(
                new ManagedMediaKey(MediaType.ATTACHMENT, "file-id.pdf"),
                ManagedMediaUrlParser.parse("/app/api/files/file-id.pdf/download")
        );
    }

    @Test
    public void shouldNormalizeLegalQueryAndFragmentToSameManagedMediaKeyFor1012() {
        ManagedMediaKey expectedImage = new ManagedMediaKey(MediaType.ARTICLE_IMAGE, "image-id.png");
        assertEquals(expectedImage, ManagedMediaUrlParser.parse("/uploads/images/image-id.png?cache=1"));
        assertEquals(expectedImage, ManagedMediaUrlParser.parse("/uploads/images/image-id.png#preview"));
        assertEquals(expectedImage, ManagedMediaUrlParser.parse("/uploads/images/image-id.png?v=2&w=800#preview"));
        assertEquals(expectedImage, ManagedMediaUrlParser.parse("/app/uploads/images/image-id.png?v=3#top"));

        ManagedMediaKey expectedAvatar = new ManagedMediaKey(MediaType.AVATAR, "avatar-id.jpg");
        assertEquals(expectedAvatar, ManagedMediaUrlParser.parse("/uploads/avatars/avatar-id.jpg?t=1700000"));

        ManagedMediaKey expectedAttachment = new ManagedMediaKey(MediaType.ATTACHMENT, "doc-id.pdf");
        assertEquals(
                expectedAttachment,
                ManagedMediaUrlParser.parse("/api/files/doc-id.pdf/download?download=1#page=2")
        );
    }

    @Test
    public void shouldRejectExternalUrlsEncodedPathSegmentsTraversalWhitespaceAndPhysicalPrefixes() {
        assertThrows(IllegalArgumentException.class,
                () -> ManagedMediaUrlParser.parse("https://example.com/uploads/images/image-id.png"));
        assertThrows(IllegalArgumentException.class,
                () -> ManagedMediaUrlParser.parse("//example.com/uploads/images/image-id.png"));
        assertThrows(IllegalArgumentException.class,
                () -> ManagedMediaUrlParser.parse("/uploads/images/%2e%2e/secret.png"));
        assertThrows(IllegalArgumentException.class,
                () -> ManagedMediaUrlParser.parse("/uploads/images/image-id.png%2fsecret"));
        assertThrows(IllegalArgumentException.class,
                () -> ManagedMediaUrlParser.parse("/uploads/images/bad%20name.png?v=1"));
        assertThrows(IllegalArgumentException.class,
                () -> ManagedMediaUrlParser.parse("/uploads/images/image_image-id.png"));
        assertThrows(IllegalArgumentException.class,
                () -> ManagedMediaUrlParser.parse("/uploads/images/image_image-id.png?v=1"));
        assertThrows(IllegalArgumentException.class,
                () -> ManagedMediaUrlParser.parse("/uploads/images/../image-id.png"));
        assertThrows(IllegalArgumentException.class,
                () -> ManagedMediaUrlParser.parse("/uploads/images/image-id.png?v=1\r\nX-Injected:1"));
        assertThrows(IllegalArgumentException.class,
                () -> ManagedMediaUrlParser.parse("/uploads/images/?v=1"));
    }

    @Test
    public void shouldMarkOnlyLocalManagedLookingPathsAsReviewCandidates() {
        assertTrue(ManagedMediaUrlParser.isPotentialManagedUrl(
                "/tenant/blog/uploads/images/bad%20name.png"));
        assertTrue(ManagedMediaUrlParser.isPotentialManagedUrl(
                "/tenant/blog/api/files/bad%20name.pdf/download"));
        assertTrue(ManagedMediaUrlParser.isPotentialManagedUrl(
                "/uploads?foo=1"));
        assertTrue(ManagedMediaUrlParser.isPotentialManagedUrl(
                "/uploads%2fimages/a.png"));
        assertFalse(ManagedMediaUrlParser.isPotentialManagedUrl(
                "https://example.com/uploads/images/image-id.png"));
        assertFalse(ManagedMediaUrlParser.isPotentialManagedUrl("#section"));
        assertFalse(ManagedMediaUrlParser.isPotentialManagedUrl("/articles/42"));
    }
}
