package com.blog.media;

import com.blog.media.model.ManagedMediaKey;
import com.blog.media.model.MediaReferenceType;
import com.blog.media.model.MediaType;
import com.blog.media.service.MediaReferenceExtractor;
import org.junit.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * 文章媒体引用提取器测试（覆盖 10.12 query/fragment 规范化与伪路径显式识别）。
 */
public class MediaReferenceExtractorTest {

    @Test
    public void shouldClassifyAndDeduplicateBareQueryFragmentAndContextPathReferences() {
        String sanitizedHtml = "<p><img src=\"/uploads/images/image-a.png\"></p>"
                + "<p><img src=\"/uploads/images/image-a.png?cache=1\"></p>"
                + "<p><img src=\"/uploads/images/image-a.png#preview\"></p>"
                + "<p><img src=\"/app/uploads/images/image-a.png?v=2#top\"></p>"
                + "<p><a href=\"/app/api/files/file-a.pdf/download?inline=0#page=1\">附件</a></p>";

        MediaReferenceExtractor.ExtractionResult detailed = MediaReferenceExtractor.extractDetailed(
                sanitizedHtml,
                "/uploads/images/cover.webp?v=1"
        );

        assertFalse("合法带 query/fragment 的站内媒体不应记为非法路径", detailed.hasInvalidManagedUrls());
        Map<ManagedMediaKey, Set<MediaReferenceType>> references = detailed.getReferences();
        assertEquals(3, references.size());
        assertEquals(
                Set.of(MediaReferenceType.ARTICLE_CONTENT),
                references.get(new ManagedMediaKey(MediaType.ARTICLE_IMAGE, "image-a.png"))
        );
        assertEquals(
                Set.of(MediaReferenceType.ARTICLE_CONTENT),
                references.get(new ManagedMediaKey(MediaType.ATTACHMENT, "file-a.pdf"))
        );
        assertEquals(
                Set.of(MediaReferenceType.ARTICLE_COVER),
                references.get(new ManagedMediaKey(MediaType.ARTICLE_IMAGE, "cover.webp"))
        );
    }

    @Test
    public void shouldIgnoreExternalLinksAndAnchorsWhileCapturingQueryNormalizedManagedImage() {
        String sanitizedHtml = "<p><a href=\"https://example.com/a.pdf\">外链</a>"
                + "<a href=\"#section\">锚点</a>"
                + "<a href=\"/articles/12\">站内文章</a>"
                + "<img src=\"https://example.com/image.png\">"
                + "<img src=\"/uploads/images/image-a.png?cache=1\"></p>";

        MediaReferenceExtractor.ExtractionResult detailed = MediaReferenceExtractor.extractDetailed(
                sanitizedHtml,
                "https://example.com/cover.png"
        );

        assertFalse(detailed.hasInvalidManagedUrls());
        assertEquals(1, detailed.getReferences().size());
        assertEquals(
                Set.of(MediaReferenceType.ARTICLE_CONTENT),
                detailed.getReferences().get(new ManagedMediaKey(MediaType.ARTICLE_IMAGE, "image-a.png"))
        );
    }

    @Test
    public void shouldFlagInvalidLocalManagedUrlsForStrictRejectionOrManualReview() {
        String html = "<img src=\"/tenant/blog/uploads/images/bad%20name.png\">"
                + "<img src=\"/uploads/images/image_physical-prefix.png\">"
                + "<img src=\"/uploads/images/../traversal.png\">"
                + "<a href=\"https://example.com/ok.pdf\">外链</a>";

        MediaReferenceExtractor.ExtractionResult detailed = MediaReferenceExtractor.extractDetailed(
                html,
                "/tenant/blog/uploads/avatars/avatar-id.jpg"
        );

        assertTrue(detailed.hasInvalidManagedUrls());
        assertEquals(4, detailed.getInvalidManagedUrls().size());
        assertEquals(
                4,
                MediaReferenceExtractor.countManualReviewCandidates(
                        html,
                        "/tenant/blog/uploads/avatars/avatar-id.jpg"
                )
        );
    }
}
