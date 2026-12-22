package com.blog.service.impl;

import com.blog.api.support.HtmlContentSanitizer;
import com.blog.entity.Article;
import com.blog.exception.BusinessException;
import com.blog.mapper.ArticleMapper;
import com.blog.mapper.CategoryMapper;
import com.blog.mapper.CommentMapper;
import com.blog.mapper.MediaMapper;
import com.blog.media.service.MediaReferenceService;
import com.blog.service.ArticleService;
import com.blog.service.CacheKeys;
import com.blog.service.CacheService;
import com.blog.util.HtmlEscapeUtil;
import com.blog.util.PaginationValidator;
import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * 文章服务实现类。
 * <p>
 * 全面基于 MyBatis Mapper 与 Spring {@code @Transactional} 声明式事务实现，
 * 保障富文本 OWASP 清洗、纯文本 {@code HtmlUtils.htmlEscape} 转义、媒体引用同事务同步（10.12/10.13）、
 * 批删真实行数返回（10.16）与动态组合筛选排序（10.20）。
 */
@Service
public class ArticleServiceImpl implements ArticleService {

    private static final Logger LOGGER = LoggerFactory.getLogger(ArticleServiceImpl.class);

    private final ArticleMapper articleMapper;
    private final CategoryMapper categoryMapper;
    private final CommentMapper commentMapper;
    private final MediaMapper mediaMapper;
    private final MediaReferenceService mediaReferenceService;
    private final CacheService cacheService;

    @Autowired
    public ArticleServiceImpl(
            ArticleMapper articleMapper,
            CategoryMapper categoryMapper,
            CommentMapper commentMapper,
            MediaMapper mediaMapper,
            MediaReferenceService mediaReferenceService,
            CacheService cacheService
    ) {
        this.articleMapper = Objects.requireNonNull(articleMapper, "articleMapper 不能为空");
        this.categoryMapper = Objects.requireNonNull(categoryMapper, "categoryMapper 不能为空");
        this.commentMapper = Objects.requireNonNull(commentMapper, "commentMapper 不能为空");
        this.mediaMapper = Objects.requireNonNull(mediaMapper, "mediaMapper 不能为空");
        this.mediaReferenceService = Objects.requireNonNull(
                mediaReferenceService, "mediaReferenceService 不能为空"
        );
        this.cacheService = Objects.requireNonNull(cacheService, "cacheService 不能为空");
    }

    /**
     * 兼容不校验分类存在性的轻量单测构造器。
     */
    public ArticleServiceImpl(
            ArticleMapper articleMapper,
            CommentMapper commentMapper,
            MediaMapper mediaMapper,
            MediaReferenceService mediaReferenceService,
            CacheService cacheService
    ) {
        this.articleMapper = Objects.requireNonNull(articleMapper, "articleMapper 不能为空");
        this.categoryMapper = null;
        this.commentMapper = Objects.requireNonNull(commentMapper, "commentMapper 不能为空");
        this.mediaMapper = Objects.requireNonNull(mediaMapper, "mediaMapper 不能为空");
        this.mediaReferenceService = Objects.requireNonNull(
                mediaReferenceService, "mediaReferenceService 不能为空"
        );
        this.cacheService = Objects.requireNonNull(cacheService, "cacheService 不能为空");
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public String publish(Article article) {
        if (article == null) {
            return "文章信息不能为空";
        }
        if (article.getTitle() == null || article.getTitle().trim().isEmpty()) {
            return "文章标题不能为空";
        }
        if (article.getContent() == null || article.getContent().trim().isEmpty()) {
            return "文章内容不能为空";
        }
        if (article.getCategoryId() == null) {
            return "请选择文章分类";
        }
        if (article.getUserId() == null) {
            return "用户未登录";
        }

        String safeTitle = HtmlEscapeUtil.normalizePlainText(article.getTitle());
        if (safeTitle.length() > 200) {
            return "文章标题不能超过200个字符";
        }
        String coverError = validateCoverImage(article.getCoverImage());
        if (coverError != null) {
            return coverError;
        }
        if (categoryMapper != null && categoryMapper.selectById(article.getCategoryId()) == null) {
            return "所选分类不存在";
        }
        article.setTitle(safeTitle);

        // 富文本在 Service 边界统一通过 OWASP 白名单清洗，清洗后仍须包含有效文本或媒体，防止纯脚本标签入空文。
        String sanitizedContent = HtmlContentSanitizer.sanitize(article.getContent());
        if (!hasMeaningfulContent(sanitizedContent)) {
            return "文章内容不能为空";
        }
        article.setContent(sanitizedContent);
        article.setSummary(buildSafeSummary(article.getSummary(), sanitizedContent));
        if (article.getStatus() == null) {
            article.setStatus(1);
        }

        int inserted = articleMapper.insert(article);
        if (inserted <= 0 || article.getId() == null) {
            throw new IllegalStateException("新增文章未生成有效 ID");
        }
        mediaReferenceService.syncArticleReferences(
                article.getId(),
                article.getContent(),
                article.getCoverImage()
        );
        evictCategoryCachesAfterCommit();
        LOGGER.info(
                "[ArticleServiceImpl#publish] 文章发布完成，articleId={}，userId={}，status={}",
                article.getId(),
                article.getUserId(),
                article.getStatus()
        );
        return null;
    }

    @Override
    public Article findById(Integer id) {
        if (id == null) {
            return null;
        }
        return articleMapper.selectById(id);
    }

    @Override
    public Article findVisibleById(Integer id, Integer viewerUserId, boolean isAdmin) {
        Article article = findById(id);
        if (article == null) {
            return null;
        }
        if (Integer.valueOf(1).equals(article.getStatus())) {
            return article;
        }
        if (isAdmin || (viewerUserId != null && Objects.equals(viewerUserId, article.getUserId()))) {
            return article;
        }
        return null;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public String update(Article article) {
        if (article == null || article.getId() == null) {
            return "文章ID不能为空";
        }
        if (article.getTitle() == null || article.getTitle().trim().isEmpty()) {
            return "文章标题不能为空";
        }
        if (article.getContent() == null || article.getContent().trim().isEmpty()) {
            return "文章内容不能为空";
        }
        if (article.getCategoryId() == null) {
            return "请选择文章分类";
        }

        String safeTitle = HtmlEscapeUtil.normalizePlainText(article.getTitle());
        if (safeTitle.length() > 200) {
            return "文章标题不能超过200个字符";
        }
        String coverError = validateCoverImage(article.getCoverImage());
        if (coverError != null) {
            return coverError;
        }
        if (categoryMapper != null && categoryMapper.selectById(article.getCategoryId()) == null) {
            return "所选分类不存在";
        }
        article.setTitle(safeTitle);
        String sanitizedContent = HtmlContentSanitizer.sanitize(article.getContent());
        if (!hasMeaningfulContent(sanitizedContent)) {
            return "文章内容不能为空";
        }
        article.setContent(sanitizedContent);
        article.setSummary(buildSafeSummary(article.getSummary(), sanitizedContent));

        int updated = articleMapper.update(article);
        if (updated <= 0) {
            throw BusinessException.notFound("文章不存在");
        }
        mediaReferenceService.syncArticleReferences(
                article.getId(),
                article.getContent(),
                article.getCoverImage()
        );
        evictCategoryCachesAfterCommit();
        return null;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean delete(Integer articleId) {
        if (articleId == null || articleId <= 0) {
            return false;
        }
        commentMapper.deleteByArticleId(articleId);
        mediaMapper.deleteArticleReferencesByArticleId(articleId);
        int deleted = articleMapper.deleteById(articleId);
        if (deleted > 0) {
            evictCategoryCachesAfterCommit();
            return true;
        }
        return false;
    }

    @Override
    public PageInfo<Article> findPageByCondition(
            Integer status,
            Integer categoryId,
            Integer userId,
            String keyword,
            String sortBy,
            String sortOrder,
            int page,
            int pageSize
    ) {
        PaginationValidator.validate(page, pageSize);
        String trimmedKeyword = keyword == null || keyword.trim().isEmpty() ? null : keyword.trim();
        PageHelper.startPage(page, pageSize);
        try {
            List<Article> list = articleMapper.selectByCondition(
                    status,
                    categoryId,
                    userId,
                    trimmedKeyword,
                    sortBy,
                    sortOrder
            );
            return new PageInfo<>(list);
        } finally {
            PageHelper.clearPage();
        }
    }

    @Override
    public PageInfo<Article> findPublishedPage(
            Integer categoryId,
            String keyword,
            String sortBy,
            String sortOrder,
            int page,
            int pageSize
    ) {
        return findPageByCondition(1, categoryId, null, keyword, sortBy, sortOrder, page, pageSize);
    }

    @Override
    public List<Article> findPublished(int page, int pageSize) {
        return findPublishedPage(null, null, null, null, page, pageSize).getList();
    }

    @Override
    public int getPublishedTotalCount() {
        return articleMapper.countByCondition(1, null, null, null);
    }

    @Override
    public List<Article> findByCategory(Integer categoryId, int page, int pageSize) {
        return findPublishedPage(categoryId, null, null, null, page, pageSize).getList();
    }

    @Override
    public int getCountByCategory(Integer categoryId) {
        return articleMapper.countByCondition(1, categoryId, null, null);
    }

    @Override
    public List<Article> search(String keyword, int page, int pageSize) {
        return findPublishedPage(null, keyword, null, null, page, pageSize).getList();
    }

    @Override
    public int getSearchTotalCount(String keyword) {
        String trimmed = keyword == null || keyword.trim().isEmpty() ? null : keyword.trim();
        return articleMapper.countByCondition(1, null, null, trimmed);
    }

    @Override
    public List<Article> findByUserId(Integer userId, int page, int pageSize) {
        return findPageByCondition(null, null, userId, null, null, null, page, pageSize).getList();
    }

    @Override
    public int getCountByUserId(Integer userId) {
        return articleMapper.countByCondition(null, null, userId, null);
    }

    @Override
    public void incrementViewCount(Integer articleId) {
        if (articleId == null || articleId <= 0) {
            return;
        }
        articleMapper.incrementViewCount(articleId);
    }

    @Override
    public List<Article> findAll(int page, int pageSize) {
        return findPageByCondition(null, null, null, null, null, null, page, pageSize).getList();
    }

    @Override
    public int getAllTotalCount() {
        return articleMapper.countByCondition(null, null, null, null);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int batchDelete(List<Integer> ids) {
        if (ids == null || ids.isEmpty()) {
            throw new IllegalArgumentException("请选择要删除的文章");
        }
        Set<Integer> deduplicated = new LinkedHashSet<>();
        for (Integer id : ids) {
            if (id == null || id <= 0) {
                throw new IllegalArgumentException("批量删除文章 ID 必须全部为正整数");
            }
            deduplicated.add(id);
        }
        List<Integer> uniqueIds = new ArrayList<>(deduplicated);

        commentMapper.deleteByArticleIds(uniqueIds);
        for (Integer articleId : uniqueIds) {
            mediaMapper.deleteArticleReferencesByArticleId(articleId);
        }
        int deletedArticles = articleMapper.deleteByIds(uniqueIds);
        if (deletedArticles > 0) {
            evictCategoryCachesAfterCommit();
        }
        LOGGER.info(
                "[ArticleServiceImpl#batchDelete] 批量删除完成，requestedUnique={}，deletedArticles={}",
                uniqueIds.size(),
                deletedArticles
        );
        return deletedArticles;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int batchDelete(Integer[] ids) {
        if (ids == null || ids.length == 0) {
            throw new IllegalArgumentException("请选择要删除的文章");
        }
        return batchDelete(Arrays.asList(ids));
    }

    @Override
    public List<Article> findAll() {
        return articleMapper.selectAllForExport();
    }

    private static String validateCoverImage(String coverImage) {
        if (coverImage != null && coverImage.trim().length() > 255) {
            return "封面地址不能超过255个字符";
        }
        return null;
    }

    private static boolean hasMeaningfulContent(String sanitizedHtml) {
        if (sanitizedHtml == null || sanitizedHtml.trim().isEmpty()) {
            return false;
        }
        // 允许纯图片或附件链接作为有效正文，但纯空白或全被白名单剥离的非法脚本不得入库。
        String lower = sanitizedHtml.toLowerCase();
        if (lower.contains("<img") || lower.contains("<a ")) {
            return true;
        }
        String plain = HtmlEscapeUtil.unescapeToPlainText(sanitizedHtml.replaceAll("<[^>]+>", " "))
                .replace('\u00A0', ' ')
                .trim();
        return !plain.isEmpty();
    }

    private String buildSafeSummary(String providedSummary, String sanitizedHtmlContent) {
        if (providedSummary != null && !providedSummary.trim().isEmpty()) {
            String normalized = HtmlEscapeUtil.normalizePlainText(providedSummary);
            return normalized.length() <= 500 ? normalized : normalized.substring(0, 500);
        }
        // 先剥离标签并还原 OWASP 清洗器产生的实体，再按纯文本安全截断，避免实体被拦腰劈断或渲染乱码。
        String stripped = sanitizedHtmlContent == null
                ? ""
                : sanitizedHtmlContent.replaceAll("<[^>]+>", " ");
        String plainText = HtmlEscapeUtil.unescapeToPlainText(stripped)
                .replaceAll("\\s+", " ")
                .trim();
        if (plainText.length() > 200) {
            return plainText.substring(0, 200) + "...";
        }
        return plainText;
    }

    private void evictCategoryCachesAfterCommit() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    cacheService.deleteByPrefix(CacheKeys.CATEGORY_PREFIX);
                }
            });
        } else {
            cacheService.deleteByPrefix(CacheKeys.CATEGORY_PREFIX);
        }
    }
}
