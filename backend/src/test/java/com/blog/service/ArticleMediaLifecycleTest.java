package com.blog.service;

import com.blog.entity.Article;
import com.blog.mapper.ArticleMapper;
import com.blog.mapper.CommentMapper;
import com.blog.mapper.MediaMapper;
import com.blog.media.service.MediaReferenceService;
import com.blog.service.impl.ArticleServiceImpl;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 验证文章发布/更新与媒体引用同步在声明式事务边界内协同工作，失败时抛出异常触发回滚。
 */
public class ArticleMediaLifecycleTest {

    @Test
    public void publishShouldSyncReferencesFromSanitizedContentAndEvictCategoryCache() {
        ArticleMapper articleMapper = mock(ArticleMapper.class);
        MediaReferenceService mediaReferences = mock(MediaReferenceService.class);
        CacheService cacheService = mock(CacheService.class);
        Article article = validArticle();
        when(articleMapper.insert(same(article))).thenAnswer(invocation -> {
            article.setId(7);
            return 1;
        });

        String result = new ArticleServiceImpl(
                articleMapper,
                mock(CommentMapper.class),
                mock(MediaMapper.class),
                mediaReferences,
                cacheService
        ).publish(article);

        assertNull(result);
        ArgumentCaptor<String> content = ArgumentCaptor.forClass(String.class);
        verify(mediaReferences).syncArticleReferences(eq(7), content.capture(), isNull(String.class));
        assertEquals("<p>正文</p><img src=\"/uploads/images/image-a.png\" />", content.getValue());
        verify(cacheService).deleteByPrefix(CacheKeys.CATEGORY_PREFIX);
    }

    @Test
    public void publishShouldPropagateFailureWhenReferenceSyncFailsToTriggerTransactionRollback() {
        ArticleMapper articleMapper = mock(ArticleMapper.class);
        MediaReferenceService mediaReferences = mock(MediaReferenceService.class);
        CacheService cacheService = mock(CacheService.class);
        Article article = validArticle();
        when(articleMapper.insert(same(article))).thenAnswer(invocation -> {
            article.setId(8);
            return 1;
        });
        doThrow(new IllegalStateException("媒体资产不可引用"))
                .when(mediaReferences)
                .syncArticleReferences(eq(8), any(String.class), isNull(String.class));

        ArticleServiceImpl service = new ArticleServiceImpl(
                articleMapper,
                mock(CommentMapper.class),
                mock(MediaMapper.class),
                mediaReferences,
                cacheService
        );

        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> service.publish(article));
        assertEquals("媒体资产不可引用", ex.getMessage());
        verify(cacheService, never()).deleteByPrefix(any());
    }

    @Test
    public void updateShouldSynchronizeReferencesAfterSanitizingContent() {
        ArticleMapper articleMapper = mock(ArticleMapper.class);
        MediaReferenceService mediaReferences = mock(MediaReferenceService.class);
        CacheService cacheService = mock(CacheService.class);
        Article article = validArticle();
        article.setId(9);
        when(articleMapper.update(same(article))).thenReturn(1);

        String result = new ArticleServiceImpl(
                articleMapper,
                mock(CommentMapper.class),
                mock(MediaMapper.class),
                mediaReferences,
                cacheService
        ).update(article);

        assertNull(result);
        verify(mediaReferences).syncArticleReferences(
                eq(9),
                eq("<p>正文</p><img src=\"/uploads/images/image-a.png\" />"),
                isNull(String.class)
        );
        verify(cacheService).deleteByPrefix(CacheKeys.CATEGORY_PREFIX);
    }

    private Article validArticle() {
        Article article = new Article();
        article.setTitle("标题");
        article.setContent("<p>正文</p><img src=\"/uploads/images/image-a.png\" onerror=\"alert(1)\">");
        article.setCategoryId(1);
        article.setUserId(2);
        article.setStatus(1);
        return article;
    }
}
