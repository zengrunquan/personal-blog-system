package com.blog.service.impl;

import com.blog.entity.Article;
import com.blog.entity.Category;
import com.blog.mapper.ArticleMapper;
import com.blog.mapper.CategoryMapper;
import com.blog.mapper.CommentMapper;
import com.blog.mapper.MediaMapper;
import com.blog.service.CacheKeys;
import com.blog.service.CacheService;
import com.blog.service.CategoryService;
import com.blog.util.HtmlEscapeUtil;
import com.blog.util.PaginationValidator;
import com.fasterxml.jackson.core.type.TypeReference;
import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 分类服务实现类。
 * <p>
 * 结合 MyBatis 多表统计、Spring 声明式级联删除事务与支持无 Redis 自动降级的热点缓存。
 */
@Service
public class CategoryServiceImpl implements CategoryService {

    private static final Logger LOGGER = LoggerFactory.getLogger(CategoryServiceImpl.class);
    private static final Duration CATEGORY_LIST_TTL = Duration.ofMinutes(10);
    private static final Duration CATEGORY_COUNT_TTL = Duration.ofMinutes(5);
    private static final TypeReference<List<Category>> CATEGORY_LIST_TYPE =
            new TypeReference<List<Category>>() {};

    private final CategoryMapper categoryMapper;
    private final ArticleMapper articleMapper;
    private final CommentMapper commentMapper;
    private final MediaMapper mediaMapper;
    private final CacheService cacheService;

    @Autowired
    public CategoryServiceImpl(
            CategoryMapper categoryMapper,
            ArticleMapper articleMapper,
            CommentMapper commentMapper,
            MediaMapper mediaMapper,
            CacheService cacheService
    ) {
        this.categoryMapper = Objects.requireNonNull(categoryMapper, "categoryMapper 不能为空");
        this.articleMapper = Objects.requireNonNull(articleMapper, "articleMapper 不能为空");
        this.commentMapper = Objects.requireNonNull(commentMapper, "commentMapper 不能为空");
        this.mediaMapper = Objects.requireNonNull(mediaMapper, "mediaMapper 不能为空");
        this.cacheService = Objects.requireNonNull(cacheService, "cacheService 不能为空");
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public String add(String name, String description) {
        return add(name, description, 0);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public String add(String name, String description, int sortOrder) {
        if (name == null || name.trim().isEmpty()) {
            return "分类名称不能为空";
        }
        String safeName = HtmlEscapeUtil.normalizePlainText(name);
        if (safeName.length() > 50) {
            return "分类名称不能超过50个字符";
        }
        String safeDescription = HtmlEscapeUtil.normalizeNullablePlainText(description);
        if (safeDescription != null && safeDescription.length() > 200) {
            return "分类描述不能超过200个字符";
        }
        if (categoryMapper.countByName(safeName) > 0) {
            return "分类名称已存在";
        }

        Category category = new Category(safeName, safeDescription);
        category.setSortOrder(Math.max(sortOrder, 0));

        int inserted = categoryMapper.insert(category);
        if (inserted > 0) {
            evictCategoryCachesAfterCommit();
            return null;
        }
        return "添加分类失败";
    }

    @Override
    public Category findById(Integer id) {
        if (id == null) {
            return null;
        }
        return categoryMapper.selectById(id);
    }

    @Override
    public List<Category> findAll() {
        Optional<List<Category>> cached = cacheService.get(CacheKeys.CATEGORIES_ALL, CATEGORY_LIST_TYPE);
        if (cached.isPresent()) {
            return cached.get();
        }
        List<Category> categories = categoryMapper.selectAll();
        List<Category> safeList = categories == null ? Collections.emptyList() : categories;
        cacheService.set(CacheKeys.CATEGORIES_ALL, safeList, CATEGORY_LIST_TTL);
        return safeList;
    }

    @Override
    public PageInfo<Category> findPage(int page, int pageSize) {
        PaginationValidator.validate(page, pageSize);
        PageHelper.startPage(page, pageSize);
        try {
            List<Category> list = categoryMapper.selectAll();
            return new PageInfo<>(list);
        } finally {
            PageHelper.clearPage();
        }
    }

    @Override
    public List<Category> findByPage(int page, int pageSize) {
        return findPage(page, pageSize).getList();
    }

    @Override
    public int getTotalCount() {
        return categoryMapper.countAll();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public String update(Category category) {
        if (category == null || category.getId() == null) {
            return "分类ID不能为空";
        }
        if (category.getName() == null || category.getName().trim().isEmpty()) {
            return "分类名称不能为空";
        }
        String safeName = HtmlEscapeUtil.normalizePlainText(category.getName());
        if (safeName.length() > 50) {
            return "分类名称不能超过50个字符";
        }
        String safeDescription = HtmlEscapeUtil.normalizeNullablePlainText(category.getDescription());
        if (safeDescription != null && safeDescription.length() > 200) {
            return "分类描述不能超过200个字符";
        }

        Category existing = categoryMapper.selectByName(safeName);
        if (existing != null && !existing.getId().equals(category.getId())) {
            return "分类名称已存在";
        }

        category.setName(safeName);
        category.setDescription(safeDescription);
        if (category.getSortOrder() == null || category.getSortOrder() < 0) {
            category.setSortOrder(0);
        }

        int updated = categoryMapper.update(category);
        if (updated > 0) {
            evictCategoryCachesAfterCommit();
            return null;
        }
        return "更新分类失败";
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean delete(Integer categoryId) {
        if (categoryId == null || categoryId <= 0) {
            return false;
        }
        // 在同一声明式事务内清理该分类下文章的媒体引用、评论与文章，最后删除分类本身。
        List<Article> categoryArticles = articleMapper.selectByCondition(
                null, categoryId, null, null, null, null
        );
        if (categoryArticles != null) {
            for (Article article : categoryArticles) {
                if (article != null && article.getId() != null) {
                    mediaMapper.deleteArticleReferencesByArticleId(article.getId());
                }
            }
        }
        commentMapper.deleteByCategoryId(categoryId);
        articleMapper.deleteByCategoryId(categoryId);
        int deleted = categoryMapper.deleteById(categoryId);
        if (deleted > 0) {
            evictCategoryCachesAfterCommit();
            LOGGER.info("[CategoryServiceImpl#delete] 分类级联删除成功，categoryId={}", categoryId);
            return true;
        }
        return false;
    }

    @Override
    public List<Category> findAllWithPublishedArticleCount() {
        Optional<List<Category>> cached = cacheService.get(
                CacheKeys.CATEGORIES_PUBLIC_COUNTS,
                CATEGORY_LIST_TYPE
        );
        if (cached.isPresent()) {
            return cached.get();
        }
        List<Category> categories = categoryMapper.selectAllWithPublishedArticleCount();
        List<Category> safeList = categories == null ? Collections.emptyList() : categories;
        cacheService.set(CacheKeys.CATEGORIES_PUBLIC_COUNTS, safeList, CATEGORY_COUNT_TTL);
        return safeList;
    }

    @Override
    public List<Category> findAllWithAllArticleCount() {
        Optional<List<Category>> cached = cacheService.get(
                CacheKeys.CATEGORIES_ADMIN_COUNTS,
                CATEGORY_LIST_TYPE
        );
        if (cached.isPresent()) {
            return cached.get();
        }
        List<Category> categories = categoryMapper.selectAllWithAllArticleCount();
        List<Category> safeList = categories == null ? Collections.emptyList() : categories;
        cacheService.set(CacheKeys.CATEGORIES_ADMIN_COUNTS, safeList, CATEGORY_COUNT_TTL);
        return safeList;
    }

    @Override
    public List<Category> findAllWithArticleCount() {
        return findAllWithPublishedArticleCount();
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
