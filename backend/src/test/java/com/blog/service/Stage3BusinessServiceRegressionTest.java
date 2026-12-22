package com.blog.service;

import com.blog.entity.Article;
import com.blog.entity.Category;
import com.blog.entity.Comment;
import com.blog.entity.User;
import com.blog.exception.BusinessException;
import com.blog.mapper.ArticleMapper;
import com.blog.mapper.CategoryMapper;
import com.blog.mapper.CommentMapper;
import com.blog.mapper.MediaMapper;
import com.blog.mapper.UserMapper;
import com.blog.media.service.MediaReferenceService;
import com.blog.service.impl.ArticleServiceImpl;
import com.blog.service.impl.CacheServiceImpl;
import com.blog.service.impl.CategoryServiceImpl;
import com.blog.service.impl.CommentServiceImpl;
import com.blog.service.impl.UserServiceImpl;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.pagehelper.PageInfo;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

import java.lang.reflect.Method;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 阶段 3 业务 Service 回归测试：
 * 覆盖 10.14 草稿评论矩阵、10.16 批删入参校验/去重/真实行数、10.19 分类统计口径与缓存失效、
 * 10.20 组合筛选排序、HtmlUtils.htmlEscape 纯文本转义与 Spring 声明式事务真实回滚。
 */
class Stage3BusinessServiceRegressionTest {

    @Test
    void commentPolicy1014ShouldReturn404ForOthersDraftAnd400ForOwnOrAdminDraft() {
        CommentMapper commentMapper = mock(CommentMapper.class);
        ArticleMapper articleMapper = mock(ArticleMapper.class);
        CommentService service = new CommentServiceImpl(commentMapper, articleMapper);

        Article draft = new Article();
        draft.setId(50);
        draft.setUserId(99);
        draft.setStatus(0);
        when(articleMapper.selectById(50)).thenReturn(draft);
        when(articleMapper.selectById(999)).thenReturn(null);

        // 不存在文章 -> 404
        BusinessException missingEx = assertThrows(
                BusinessException.class,
                () -> service.addComment("试探", 7, false, 999)
        );
        assertEquals(404, missingEx.getStatus());

        // 普通他人在他人草稿下评论 -> 与不存在完全一致的 404，防止探测存在性
        BusinessException otherDraftEx = assertThrows(
                BusinessException.class,
                () -> service.addComment("探测他人草稿", 7, false, 50)
        );
        assertEquals(404, otherDraftEx.getStatus());
        assertEquals(missingEx.getMessage(), otherDraftEx.getMessage());

        // 作者本人在自己草稿下评论 -> 400 禁止评论草稿
        BusinessException ownDraftEx = assertThrows(
                BusinessException.class,
                () -> service.addComment("自己评草稿", 99, false, 50)
        );
        assertEquals(400, ownDraftEx.getStatus());
        assertEquals("DRAFT_COMMENT_FORBIDDEN", ownDraftEx.getCode());

        // 管理员在他人草稿下评论 -> 400 禁止评论草稿
        BusinessException adminDraftEx = assertThrows(
                BusinessException.class,
                () -> service.addComment("管理员评草稿", 1, true, 50)
        );
        assertEquals(400, adminDraftEx.getStatus());
        assertEquals("DRAFT_COMMENT_FORBIDDEN", adminDraftEx.getCode());

        verify(commentMapper, never()).insert(any());

        // 已发布文章允许评论，且保留纯文本原文入库（避免 Vue 文本插值重复转义导致乱码）
        Article published = new Article();
        published.setId(51);
        published.setUserId(99);
        published.setStatus(1);
        when(articleMapper.selectById(51)).thenReturn(published);
        when(commentMapper.insert(any(Comment.class))).thenReturn(1);

        assertNull(service.addComment("  Spring & Vue <script>alert('xss')</script>  ", 7, false, 51));
        ArgumentCaptor<Comment> commentCaptor = ArgumentCaptor.forClass(Comment.class);
        verify(commentMapper).insert(commentCaptor.capture());
        assertEquals("Spring & Vue <script>alert('xss')</script>", commentCaptor.getValue().getContent());
    }

    @Test
    void batchDelete1016ShouldRejectInvalidIdsDeduplicateAndReturnRealDeletedRowCount() {
        ArticleMapper articleMapper = mock(ArticleMapper.class);
        CommentMapper commentMapper = mock(CommentMapper.class);
        MediaMapper mediaMapper = mock(MediaMapper.class);
        CacheService cacheService = mock(CacheService.class);
        ArticleService service = new ArticleServiceImpl(
                articleMapper, commentMapper, mediaMapper, mock(MediaReferenceService.class), cacheService
        );

        // 拒绝 null、空集合、含 null 或非正整数
        assertThrows(IllegalArgumentException.class, () -> service.batchDelete((List<Integer>) null));
        assertThrows(IllegalArgumentException.class, () -> service.batchDelete(Collections.emptyList()));
        assertThrows(IllegalArgumentException.class, () -> service.batchDelete(Arrays.asList(1, null)));
        assertThrows(IllegalArgumentException.class, () -> service.batchDelete(new Integer[]{2, 0}));
        assertThrows(IllegalArgumentException.class, () -> service.batchDelete(List.of(3, -5)));
        verifyNoInteractions(articleMapper, commentMapper, mediaMapper, cacheService);

        // 去重并返回 article 表真实受影响行数（不混入 comment 删除行数）
        when(commentMapper.deleteByArticleIds(List.of(3, 1, 999))).thenReturn(10);
        when(articleMapper.deleteByIds(List.of(3, 1, 999))).thenReturn(2);

        int deleted = service.batchDelete(new Integer[]{3, 1, 3, 999, 1});

        assertEquals(2, deleted);
        verify(commentMapper).deleteByArticleIds(List.of(3, 1, 999));
        verify(mediaMapper).deleteArticleReferencesByArticleId(3);
        verify(mediaMapper).deleteArticleReferencesByArticleId(1);
        verify(mediaMapper).deleteArticleReferencesByArticleId(999);
        verify(articleMapper).deleteByIds(List.of(3, 1, 999));
        verify(cacheService).deleteByPrefix(CacheKeys.CATEGORY_PREFIX);

        // 全部 ID 不存在时返回 0 且不误触发缓存清理
        CacheService zeroCache = mock(CacheService.class);
        ArticleMapper zeroArticleMapper = mock(ArticleMapper.class);
        when(zeroArticleMapper.deleteByIds(List.of(888))).thenReturn(0);
        ArticleService zeroService = new ArticleServiceImpl(
                zeroArticleMapper, mock(CommentMapper.class), mock(MediaMapper.class),
                mock(MediaReferenceService.class), zeroCache
        );
        assertEquals(0, zeroService.batchDelete(List.of(888)));
        verify(zeroCache, never()).deleteByPrefix(any());
    }

    @Test
    void categoryCounts1019ShouldDistinguishPublicAndAdminAndEvictCacheOnMutations() {
        CategoryMapper categoryMapper = mock(CategoryMapper.class);
        ArticleMapper articleMapper = mock(ArticleMapper.class);
        CommentMapper commentMapper = mock(CommentMapper.class);
        MediaMapper mediaMapper = mock(MediaMapper.class);
        CacheService cacheService = new CacheServiceImpl(
                null,
                new ObjectMapper(),
                Clock.fixed(Instant.parse("2026-12-21T00:00:00Z"), ZoneOffset.UTC),
                30
        );

        Category publicCat = new Category("技术", "desc");
        publicCat.setId(1);
        publicCat.setArticleCount(1);
        Category adminCat = new Category("技术", "desc");
        adminCat.setId(1);
        adminCat.setArticleCount(3);
        when(categoryMapper.selectAllWithPublishedArticleCount()).thenReturn(List.of(publicCat));
        when(categoryMapper.selectAllWithAllArticleCount()).thenReturn(List.of(adminCat));

        CategoryService categoryService = new CategoryServiceImpl(
                categoryMapper, articleMapper, commentMapper, mediaMapper, cacheService
        );

        // 首次查询命中数据库并写入本地降级缓存；二次查询直接命中缓存
        assertEquals(1, categoryService.findAllWithPublishedArticleCount().get(0).getArticleCount());
        assertEquals(1, categoryService.findAllWithPublishedArticleCount().get(0).getArticleCount());
        assertEquals(3, categoryService.findAllWithAllArticleCount().get(0).getArticleCount());
        assertEquals(3, categoryService.findAllWithAllArticleCount().get(0).getArticleCount());
        verify(categoryMapper, times(1)).selectAllWithPublishedArticleCount();
        verify(categoryMapper, times(1)).selectAllWithAllArticleCount();

        // 新增分类后应触发分类缓存失效，再次查询回源数据库，并保留原文分类名与描述
        when(categoryMapper.countByName("Java & Spring")).thenReturn(0);
        when(categoryMapper.insert(any(Category.class))).thenReturn(1);
        assertNull(categoryService.add("  Java & Spring  ", "  C++ <vector> 描述  ", 2));
        categoryService.findAllWithPublishedArticleCount();
        verify(categoryMapper, times(2)).selectAllWithPublishedArticleCount();

        // 分类级联删除必须按媒体引用 -> 评论 -> 文章 -> 分类顺序清理
        Article child = new Article();
        child.setId(77);
        when(articleMapper.selectByCondition(null, 1, null, null, null, null)).thenReturn(List.of(child));
        when(categoryMapper.deleteById(1)).thenReturn(1);
        assertTrue(categoryService.delete(1));
        verify(mediaMapper).deleteArticleReferencesByArticleId(77);
        verify(commentMapper).deleteByCategoryId(1);
        verify(articleMapper).deleteByCategoryId(1);
        verify(categoryMapper).deleteById(1);
    }

    @Test
    void articleAndUserQueries1020ShouldSupportCombinedFilterSortingAndRejectPaginationOverflow() {
        ArticleMapper articleMapper = mock(ArticleMapper.class);
        ArticleService articleService = new ArticleServiceImpl(
                articleMapper,
                mock(CommentMapper.class),
                mock(MediaMapper.class),
                mock(MediaReferenceService.class),
                mock(CacheService.class)
        );
        Article hit = new Article();
        hit.setId(10);
        hit.setTitle("SpringBoot 实战");
        when(articleMapper.selectByCondition(1, 2, null, "Spring", "viewCount", "asc"))
                .thenReturn(List.of(hit));

        PageInfo<Article> articlePage = articleService.findPublishedPage(
                2, "  Spring  ", "viewCount", "asc", 1, 10
        );
        assertEquals(1, articlePage.getList().size());
        verify(articleMapper).selectByCondition(1, 2, null, "Spring", "viewCount", "asc");

        // 分页越界拒绝（防御 10.15 int 溢出）
        assertThrows(
                IllegalArgumentException.class,
                () -> articleService.findPublishedPage(null, null, null, null, 100_001, 10)
        );
        assertThrows(
                IllegalArgumentException.class,
                () -> articleService.findPublishedPage(null, null, null, null, 1, 101)
        );

        // 用户组合筛选排序并脱敏清空密码
        UserMapper userMapper = mock(UserMapper.class);
        User stored = new User();
        stored.setId(5);
        stored.setUsername("zhangsan");
        stored.setPassword("$2a$12$secret");
        when(userMapper.selectList("zhang", 0, 1, "username", "asc")).thenReturn(List.of(stored));
        UserService userService = new UserServiceImpl(
                userMapper, mock(MediaMapper.class), new BCryptPasswordEncoder(4), mock(CacheService.class)
        );
        PageInfo<User> userPage = userService.findPage(" zhang ", 0, 1, "username", "asc", 1, 15);
        assertEquals(1, userPage.getList().size());
        assertNull(userPage.getList().get(0).getPassword());
    }

    @Test
    void plainTextShouldPreserveRawCharactersAndAutoSummaryShouldUnescapeHtmlEntities() {
        ArticleMapper articleMapper = mock(ArticleMapper.class);
        CategoryMapper categoryMapper = mock(CategoryMapper.class);
        Category category = new Category("后端", "desc");
        category.setId(1);
        when(categoryMapper.selectById(1)).thenReturn(category);

        ArticleService articleService = new ArticleServiceImpl(
                articleMapper,
                categoryMapper,
                mock(CommentMapper.class),
                mock(MediaMapper.class),
                mock(MediaReferenceService.class),
                mock(CacheService.class)
        );
        Article article = new Article();
        article.setId(12);
        article.setTitle("  Spring & MyBatis <List>  ");
        article.setSummary("  摘要 \"1\" & 'test'  ");
        article.setContent("<p>正文 &amp; 示例</p>");
        article.setCategoryId(1);
        article.setUserId(2);
        when(articleMapper.update(any(Article.class))).thenReturn(1);

        assertNull(articleService.update(article));
        assertEquals("Spring & MyBatis <List>", article.getTitle());
        assertEquals("摘要 \"1\" & 'test'", article.getSummary());

        // 自动摘要应先还原 OWASP 清洗产生的实体再截断，不得把 &amp; 暴露到卡片或截断实体
        Article autoSummaryArticle = new Article();
        autoSummaryArticle.setId(13);
        autoSummaryArticle.setTitle("自动摘要验证");
        autoSummaryArticle.setSummary("   ");
        autoSummaryArticle.setContent("<p>Spring &amp; Vue &quot;实战&quot; 笔记</p>");
        autoSummaryArticle.setCategoryId(1);
        autoSummaryArticle.setUserId(2);
        assertNull(articleService.update(autoSummaryArticle));
        assertEquals("Spring & Vue \"实战\" 笔记", autoSummaryArticle.getSummary());

        // HtmlEscapeUtil 在面向 HTML 输出上下文时仍保持幂等转义能力
        assertEquals("A &amp; B &lt;tag&gt;", com.blog.util.HtmlEscapeUtil.escapePlainText("A & B <tag>"));
        assertEquals("A &amp; B &lt;tag&gt;", com.blog.util.HtmlEscapeUtil.escapePlainText("A &amp; B &lt;tag&gt;"));
    }

    @Test
    void articleValidationShouldRejectSanitizedEmptyContentMissingCategoryAndReturn404OnMissingUpdate() {
        ArticleMapper articleMapper = mock(ArticleMapper.class);
        CategoryMapper categoryMapper = mock(CategoryMapper.class);
        Category existingCategory = new Category("技术", "desc");
        existingCategory.setId(1);
        when(categoryMapper.selectById(1)).thenReturn(existingCategory);
        when(categoryMapper.selectById(999)).thenReturn(null);

        ArticleService articleService = new ArticleServiceImpl(
                articleMapper,
                categoryMapper,
                mock(CommentMapper.class),
                mock(MediaMapper.class),
                mock(MediaReferenceService.class),
                mock(CacheService.class)
        );

        // 1. 纯脚本标签经白名单清洗后为空，必须拒绝保存为空白文章
        Article scriptOnly = new Article();
        scriptOnly.setTitle("脚本测试");
        scriptOnly.setContent("<script>alert(1)</script>");
        scriptOnly.setCategoryId(1);
        scriptOnly.setUserId(2);
        assertEquals("文章内容不能为空", articleService.publish(scriptOnly));

        // 2. 不存在的分类 ID 必须提前返回明确提示，不撞外键抛 500
        Article missingCategory = new Article();
        missingCategory.setTitle("正常标题");
        missingCategory.setContent("<p>正常正文</p>");
        missingCategory.setCategoryId(999);
        missingCategory.setUserId(2);
        assertEquals("所选分类不存在", articleService.publish(missingCategory));

        // 3. 并发更新已被删除的文章返回 0 行 -> 抛出 404 BusinessException 而非 500
        Article vanished = new Article();
        vanished.setId(88);
        vanished.setTitle("已删文章");
        vanished.setContent("<p>正文</p>");
        vanished.setCategoryId(1);
        vanished.setUserId(2);
        when(articleMapper.update(any(Article.class))).thenReturn(0);
        BusinessException notFoundEx = assertThrows(BusinessException.class, () -> articleService.update(vanished));
        assertEquals(404, notFoundEx.getStatus());
        assertEquals("NOT_FOUND", notFoundEx.getCode());
    }

    @Test
    void springDeclarativeTransactionalProxyShouldRollBackOnMediaSyncFailure() throws Exception {
        Method publishMethod = ArticleServiceImpl.class.getMethod("publish", Article.class);
        Transactional tx = publishMethod.getAnnotation(Transactional.class);
        assertNotNull(tx, "ArticleServiceImpl#publish 必须标注 @Transactional");

        try (AnnotationConfigApplicationContext context =
                     new AnnotationConfigApplicationContext(DeclarativeTxTestConfig.class)) {
            RecordingTransactionManager txManager = context.getBean(RecordingTransactionManager.class);
            ArticleService articleService = context.getBean(ArticleService.class);

            Article article = new Article();
            article.setTitle("事务回滚验证");
            article.setContent("<p>正文</p><img src=\"/uploads/images/missing.png\">");
            article.setCategoryId(1);
            article.setUserId(2);

            assertThrows(IllegalStateException.class, () -> articleService.publish(article));
            assertEquals(1, txManager.rollbacks.get(), "媒体引用同步异常时 Spring 代理必须回滚事务");
            assertEquals(0, txManager.commits.get(), "异常事务不得提交");
        }
    }

    @TestConfiguration
    @EnableTransactionManagement
    static class DeclarativeTxTestConfig {

        @Bean
        RecordingTransactionManager transactionManager() {
            return new RecordingTransactionManager();
        }

        @Bean
        ArticleService articleService() {
            ArticleMapper articleMapper = mock(ArticleMapper.class);
            when(articleMapper.insert(any(Article.class))).thenAnswer(invocation -> {
                ((Article) invocation.getArgument(0)).setId(100);
                return 1;
            });
            MediaReferenceService mediaReferenceService = mock(MediaReferenceService.class);
            doThrow(new IllegalStateException("模拟媒体资产不可引用"))
                    .when(mediaReferenceService)
                    .syncArticleReferences(eq(100), any(), any());
            return new ArticleServiceImpl(
                    articleMapper,
                    mock(CommentMapper.class),
                    mock(MediaMapper.class),
                    mediaReferenceService,
                    mock(CacheService.class)
            );
        }
    }

    static class RecordingTransactionManager extends AbstractPlatformTransactionManager {
        final AtomicInteger commits = new AtomicInteger();
        final AtomicInteger rollbacks = new AtomicInteger();

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            commits.incrementAndGet();
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            rollbacks.incrementAndGet();
        }
    }
}
