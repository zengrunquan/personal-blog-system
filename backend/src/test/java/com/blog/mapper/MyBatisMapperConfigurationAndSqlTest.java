package com.blog.mapper;

import com.blog.media.model.ManagedMediaKey;
import com.blog.media.model.MediaAsset;
import com.blog.media.model.MediaReference;
import com.blog.media.model.MediaReferenceType;
import com.blog.media.model.MediaStatus;
import com.blog.media.model.MediaType;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * 阶段 2 MyBatis Mapper 配置解析、动态 SQL、安全性与历史问题修复（10.13 / 10.16 / 10.19 / 10.20）回归测试。
 */
class MyBatisMapperConfigurationAndSqlTest {

    private static final List<Class<?>> MAPPER_INTERFACES = Arrays.asList(
            UserMapper.class,
            CategoryMapper.class,
            ArticleMapper.class,
            CommentMapper.class,
            MediaMapper.class
    );

    private static final List<String> MAPPER_XML_RESOURCES = Arrays.asList(
            "mapper/UserMapper.xml",
            "mapper/CategoryMapper.xml",
            "mapper/ArticleMapper.xml",
            "mapper/CommentMapper.xml",
            "mapper/MediaMapper.xml"
    );

    private static Configuration configuration;

    @BeforeAll
    static void setUpConfiguration() throws Exception {
        configuration = new Configuration(new Environment(
                "test",
                new JdbcTransactionFactory(),
                mock(DataSource.class)
        ));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.getTypeAliasRegistry().registerAliases("com.blog.entity");
        configuration.getTypeAliasRegistry().registerAliases("com.blog.media.model");

        for (String resource : MAPPER_XML_RESOURCES) {
            try (InputStream inputStream = Resources.getResourceAsStream(resource)) {
                assertNotNull(inputStream, "缺少 MyBatis XML 映射文件：" + resource);
                XMLMapperBuilder builder = new XMLMapperBuilder(
                        inputStream,
                        configuration,
                        resource,
                        configuration.getSqlFragments()
                );
                builder.parse();
            }
        }
    }

    @Test
    void allFiveMapperInterfacesShouldBeAnnotatedAndBoundToXmlStatements() {
        for (Class<?> mapperInterface : MAPPER_INTERFACES) {
            assertNotNull(
                    mapperInterface.getAnnotation(Mapper.class),
                    mapperInterface.getSimpleName() + " 必须标注 @Mapper 注解"
            );
            assertTrue(
                    configuration.hasMapper(mapperInterface),
                    mapperInterface.getSimpleName() + " 未注册到 MyBatis Configuration"
            );
            for (Method method : mapperInterface.getDeclaredMethods()) {
                if (method.isSynthetic() || method.isBridge()) {
                    continue;
                }
                String statementId = mapperInterface.getName() + "." + method.getName();
                assertTrue(
                        configuration.hasStatement(statementId),
                        "XML 缺少与 Mapper 方法对应的语句定义：" + statementId
                );
            }
        }
        assertTrue(configuration.hasResultMap(UserMapper.class.getName() + ".UserResultMap"));
        assertTrue(configuration.hasResultMap(CategoryMapper.class.getName() + ".CategoryResultMap"));
        assertTrue(configuration.hasResultMap(
                CategoryMapper.class.getName() + ".CategoryWithArticleCountResultMap"));
        assertTrue(configuration.hasResultMap(ArticleMapper.class.getName() + ".ArticleResultMap"));
        assertTrue(configuration.hasResultMap(CommentMapper.class.getName() + ".CommentResultMap"));
        assertTrue(configuration.hasResultMap(MediaMapper.class.getName() + ".MediaAssetResultMap"));
        assertTrue(configuration.hasResultMap(MediaMapper.class.getName() + ".MediaReferenceResultMap"));
    }

    @Test
    void allMapperXmlFilesShouldHaveZeroDollarInterpolationAndKeepMariaDbCompatibility() throws Exception {
        Path mapperDir = Paths.get("src", "main", "resources", "mapper");
        assertTrue(Files.isDirectory(mapperDir));

        for (String resource : MAPPER_XML_RESOURCES) {
            Path xmlFile = Paths.get("src", "main", "resources", resource);
            assertTrue(Files.isRegularFile(xmlFile), "XML 文件不存在：" + xmlFile);
            String content = Files.readString(xmlFile, StandardCharsets.UTF_8);
            assertFalse(
                    content.contains("${"),
                    "禁止在 MyBatis XML 中使用字符串拼接占位符：" + resource
            );
            String upper = content.toUpperCase(Locale.ROOT);
            assertFalse(
                    upper.contains("SKIP LOCKED"),
                    "为兼容 MariaDB 10.4 与 MySQL 8，不得使用 SKIP LOCKED：" + resource
            );
            assertFalse(
                    upper.contains("NOWAIT"),
                    "为兼容 MariaDB 10.4 与 MySQL 8，不得使用 NOWAIT：" + resource
            );
        }
    }

    @Test
    void categoryQueriesShouldSeparatePublicPublishedCountFromAdminFullCount() {
        String publicSql = normalizeSql(boundSql(
                CategoryMapper.class, "selectAllWithPublishedArticleCount", null
        ).getSql());
        String adminSql = normalizeSql(boundSql(
                CategoryMapper.class, "selectAllWithAllArticleCount", null
        ).getSql());

        assertTrue(
                publicSql.contains("LEFT JOIN article a ON c.id = a.category_id AND a.status = 1"),
                "公开分类统计必须在 LEFT JOIN ON 条件中过滤 a.status = 1，避免漏掉无已发布文章的分类：" + publicSql
        );
        assertFalse(
                publicSql.contains("WHERE a.status = 1"),
                "公开分类统计不得在 WHERE 中过滤 a.status = 1，否则会丢弃空分类或仅草稿分类"
        );
        assertTrue(publicSql.contains("GROUP BY c.id, c.name, c.description, c.sort_order, c.create_time"));

        assertTrue(
                adminSql.contains("LEFT JOIN article a ON c.id = a.category_id GROUP BY"),
                "后台分类统计必须保持全量口径（包含草稿与已发布）：" + adminSql
        );
        assertFalse(
                adminSql.contains("a.status = 1"),
                "后台分类全量统计不应过滤草稿文章：" + adminSql
        );
    }

    @Test
    void articleDynamicFilterShouldCombineStatusCategoryUserAndKeywordConsistently() {
        Map<String, Object> combined = new HashMap<>();
        combined.put("status", 1);
        combined.put("categoryId", 3);
        combined.put("userId", 7);
        combined.put("keyword", "  SpringBoot  ");
        combined.put("sortBy", "viewCount");
        combined.put("sortOrder", "asc");

        BoundSql listBound = boundSql(ArticleMapper.class, "selectByCondition", combined);
        BoundSql countBound = boundSql(ArticleMapper.class, "countByCondition", combined);

        String listSql = normalizeSql(listBound.getSql());
        String countSql = normalizeSql(countBound.getSql());

        assertTrue(listSql.contains("LEFT JOIN `user` u ON a.user_id = u.id"));
        assertTrue(listSql.contains("LEFT JOIN category c ON a.category_id = c.id"));
        assertTrue(listSql.contains("a.status = ?"));
        assertTrue(listSql.contains("a.category_id = ?"));
        assertTrue(listSql.contains("a.user_id = ?"));
        assertTrue(listSql.contains("a.title LIKE CONCAT('%', ?, '%')"));
        assertTrue(listSql.contains("a.summary LIKE CONCAT('%', ?, '%')"));
        assertTrue(listSql.endsWith("ORDER BY a.view_count ASC , a.id DESC"));
        assertEquals("SpringBoot", listBound.getAdditionalParameter("trimmedKeyword"));

        // 列表与总数必须使用完全一致的组合筛选口径
        assertTrue(countSql.contains("a.status = ?"));
        assertTrue(countSql.contains("a.category_id = ?"));
        assertTrue(countSql.contains("a.user_id = ?"));
        assertTrue(countSql.contains("a.title LIKE CONCAT('%', ?, '%')"));
        assertEquals(listBound.getParameterMappings().size(), countBound.getParameterMappings().size());

        // 空白关键词与全空条件不应产生冗余 WHERE
        Map<String, Object> empty = new HashMap<>();
        empty.put("status", null);
        empty.put("categoryId", null);
        empty.put("userId", null);
        empty.put("keyword", "   ");
        empty.put("sortBy", null);
        empty.put("sortOrder", null);

        String emptyListSql = normalizeSql(boundSql(ArticleMapper.class, "selectByCondition", empty).getSql());
        String emptyCountSql = normalizeSql(boundSql(ArticleMapper.class, "countByCondition", empty).getSql());
        assertFalse(emptyListSql.contains("WHERE a."));
        assertFalse(emptyCountSql.contains("WHERE"));
        assertTrue(emptyListSql.endsWith("ORDER BY a.create_time DESC , a.id DESC"));
    }

    @Test
    void articleAndUserSortWhitelistShouldBlockSqlInjectionAndSupportAscDesc() {
        Map<String, String> articleSortExpectations = new HashMap<>();
        articleSortExpectations.put("id", "ORDER BY a.id ASC");
        articleSortExpectations.put("title", "ORDER BY a.title ASC , a.id DESC");
        articleSortExpectations.put("viewCount", "ORDER BY a.view_count ASC , a.id DESC");
        articleSortExpectations.put("view_count", "ORDER BY a.view_count ASC , a.id DESC");
        articleSortExpectations.put("status", "ORDER BY a.status ASC , a.id DESC");
        articleSortExpectations.put("updateTime", "ORDER BY a.update_time ASC , a.id DESC");
        articleSortExpectations.put("commentCount", "ORDER BY comment_count ASC , a.id DESC");
        articleSortExpectations.put("createTime", "ORDER BY a.create_time ASC , a.id DESC");

        for (Map.Entry<String, String> entry : articleSortExpectations.entrySet()) {
            Map<String, Object> params = new HashMap<>();
            params.put("sortBy", entry.getKey());
            params.put("sortOrder", "ASC");
            String sql = normalizeSql(boundSql(ArticleMapper.class, "selectByCondition", params).getSql());
            assertTrue(sql.endsWith(entry.getValue()), "实际 SQL：" + sql);
        }

        // 注入尝试必须回退至默认安全排序
        Map<String, Object> injectedArticle = new HashMap<>();
        injectedArticle.put("sortBy", "a.id; DROP TABLE article--");
        injectedArticle.put("sortOrder", "ASC; DELETE FROM user");
        String injectedArticleSql = normalizeSql(boundSql(
                ArticleMapper.class, "selectByCondition", injectedArticle
        ).getSql());
        assertTrue(injectedArticleSql.endsWith("ORDER BY a.create_time DESC , a.id DESC"));
        assertFalse(injectedArticleSql.toUpperCase(Locale.ROOT).contains("DROP"));

        Map<String, Object> userParams = new HashMap<>();
        userParams.put("keyword", " admin ");
        userParams.put("role", 1);
        userParams.put("status", 1);
        userParams.put("sortBy", "username");
        userParams.put("sortOrder", "asc");
        BoundSql userBound = boundSql(UserMapper.class, "selectList", userParams);
        String userSql = normalizeSql(userBound.getSql());
        assertTrue(userSql.contains("username LIKE CONCAT('%', ?, '%')"));
        assertTrue(userSql.contains("AND role = ?"));
        assertTrue(userSql.contains("AND status = ?"));
        assertTrue(userSql.endsWith("ORDER BY username ASC , id DESC"));
        assertEquals("admin", userBound.getAdditionalParameter("trimmedKeyword"));

        Map<String, Object> injectedUser = new HashMap<>();
        injectedUser.put("sortBy", "password");
        injectedUser.put("sortOrder", "asc OR 1=1");
        String injectedUserSql = normalizeSql(boundSql(UserMapper.class, "selectList", injectedUser).getSql());
        assertTrue(injectedUserSql.endsWith("ORDER BY create_time DESC , id DESC"));

        // 账号状态变更必须原子递增 auth_version（10.9）
        Map<String, Object> statusParams = new HashMap<>();
        statusParams.put("userId", 2);
        statusParams.put("status", 0);
        String updateStatusSql = normalizeSql(boundSql(UserMapper.class, "updateStatus", statusParams).getSql());
        assertTrue(updateStatusSql.contains("auth_version = auth_version + 1"));
    }

    @Test
    void batchDeleteStatementsShouldUseForeachAndGuardEmptyListSafely() {
        Map<String, Object> validIds = Collections.singletonMap("ids", Arrays.asList(3, 7, 9));
        BoundSql articleBatch = boundSql(ArticleMapper.class, "deleteByIds", validIds);
        String articleBatchSql = normalizeSql(articleBatch.getSql());
        assertEquals("DELETE FROM article WHERE id IN ( ? , ? , ? )", articleBatchSql);
        assertEquals(3, articleBatch.getParameterMappings().size());

        Map<String, Object> emptyIds = Collections.singletonMap("ids", Collections.emptyList());
        String emptyArticleBatchSql = normalizeSql(boundSql(ArticleMapper.class, "deleteByIds", emptyIds).getSql());
        assertEquals("DELETE FROM article WHERE 1 = 0", emptyArticleBatchSql);

        Map<String, Object> commentIds = Collections.singletonMap("articleIds", Arrays.asList(3, 7));
        String commentBatchSql = normalizeSql(boundSql(CommentMapper.class, "deleteByArticleIds", commentIds).getSql());
        assertEquals("DELETE FROM comment WHERE article_id IN ( ? , ? )", commentBatchSql);

        Map<String, Object> emptyCommentIds = Collections.singletonMap("articleIds", null);
        String emptyCommentBatchSql = normalizeSql(boundSql(
                CommentMapper.class, "deleteByArticleIds", emptyCommentIds
        ).getSql());
        assertEquals("DELETE FROM comment WHERE 1 = 0", emptyCommentBatchSql);
    }

    @Test
    void mediaStateMachineSqlAndEnumShouldEnforceIssue1013IsolationProtocol() {
        // 1. 状态机枚举：DELETING / DELETE_FAILED / DELETED 永久禁止重新引用与激活
        assertFalse(MediaStatus.DELETING.isReferenceable());
        assertFalse(MediaStatus.DELETE_FAILED.isReferenceable());
        assertFalse(MediaStatus.DELETED.isReferenceable());
        assertTrue(MediaStatus.TEMP.isReferenceable());
        assertTrue(MediaStatus.ACTIVE.isReferenceable());
        assertTrue(MediaStatus.DELETE_PENDING.isReferenceable());
        assertTrue(MediaStatus.LEGACY_PROTECTED.isReferenceable());
        assertTrue(MediaStatus.MISSING_BINARY.isReferenceable());

        assertTrue(MediaStatus.TEMP.shouldActivateOnReference());
        assertTrue(MediaStatus.DELETE_PENDING.shouldActivateOnReference());
        assertFalse(MediaStatus.DELETE_FAILED.shouldActivateOnReference());
        assertFalse(MediaStatus.DELETING.shouldActivateOnReference());
        assertFalse(MediaStatus.DELETED.shouldActivateOnReference());

        // 2. recoverStaleClaims 必须恢复为 DELETE_FAILED，绝不能恢复为 DELETE_PENDING
        Map<String, Object> recoverParams = new HashMap<>();
        recoverParams.put("staleBefore", Instant.parse("2026-12-21T00:00:00Z"));
        recoverParams.put("retryAt", Instant.parse("2026-12-21T01:00:00Z"));
        String recoverSql = normalizeSql(boundSql(MediaMapper.class, "recoverStaleClaims", recoverParams).getSql());
        assertTrue(recoverSql.contains("SET status = 'DELETE_FAILED'"), "超时恢复必须转入 DELETE_FAILED：" + recoverSql);
        assertFalse(recoverSql.contains("DELETE_PENDING"), "超时恢复绝不能回到 DELETE_PENDING：" + recoverSql);
        assertTrue(recoverSql.contains("WHERE status = 'DELETING' AND claimed_at < ?"));

        // 3. activateAssetIfAllowed 仅允许 TEMP 与 DELETE_PENDING 激活，永久排除 DELETE_FAILED
        String activateSql = normalizeSql(boundSql(
                MediaMapper.class, "activateAssetIfAllowed", Collections.singletonMap("id", 99L)
        ).getSql());
        assertTrue(activateSql.contains("AND status IN ('TEMP', 'DELETE_PENDING')"), activateSql);
        assertFalse(activateSql.contains("DELETE_FAILED"), activateSql);
        assertFalse(activateSql.contains("DELETING"), activateSql);
        assertFalse(activateSql.contains("DELETED"), activateSql);

        // 4. selectNextDueAssetForUpdate 兼容 MariaDB 10.4 + MySQL 8，使用 LIMIT 1 FOR UPDATE 且排除保护状态
        String claimSelectSql = normalizeSql(boundSql(
                MediaMapper.class,
                "selectNextDueAssetForUpdate",
                Collections.singletonMap("now", Instant.parse("2026-12-21T01:00:00Z"))
        ).getSql());
        assertTrue(claimSelectSql.contains("status IN ('TEMP', 'DELETE_PENDING', 'DELETE_FAILED')"));
        assertTrue(claimSelectSql.contains("NOT EXISTS ( SELECT 1 FROM media_reference r WHERE r.media_id = media_asset.id )"));
        assertTrue(claimSelectSql.endsWith("ORDER BY delete_after ASC, id ASC LIMIT 1 FOR UPDATE"));
        assertFalse(claimSelectSql.contains("LEGACY_PROTECTED"));
        assertFalse(claimSelectSql.contains("MISSING_BINARY"));

        // 5. reconcileBackfillAsset 禁止覆盖删除隔离/终态记录，并支持 fillOnlyMissing 分支
        MediaAsset backfillAsset = new MediaAsset();
        backfillAsset.setId(42L);
        backfillAsset.setStatus(MediaStatus.ACTIVE);
        Map<String, Object> fillOnlyParams = new HashMap<>();
        fillOnlyParams.put("asset", backfillAsset);
        fillOnlyParams.put("expectedStatus", MediaStatus.TEMP);
        fillOnlyParams.put("fillOnlyMissing", true);
        String fillOnlySql = normalizeSql(boundSql(
                MediaMapper.class, "reconcileBackfillAsset", fillOnlyParams
        ).getSql());
        assertTrue(fillOnlySql.contains("COALESCE(original_name, ?)"));
        assertTrue(fillOnlySql.contains("delete_after = NULL"));
        assertTrue(fillOnlySql.contains("AND status NOT IN ('DELETING', 'DELETE_FAILED', 'DELETED')"));

        Map<String, Object> overwriteParams = new HashMap<>();
        overwriteParams.put("asset", backfillAsset);
        overwriteParams.put("expectedStatus", MediaStatus.MISSING_BINARY);
        overwriteParams.put("fillOnlyMissing", false);
        String overwriteSql = normalizeSql(boundSql(
                MediaMapper.class, "reconcileBackfillAsset", overwriteParams
        ).getSql());
        assertFalse(overwriteSql.contains("COALESCE("));
        assertTrue(overwriteSql.contains("AND status NOT IN ('DELETING', 'DELETE_FAILED', 'DELETED')"));

        // 6. selectByKeysForUpdate 与 batchInsertReferences
        Map<String, Object> keysParams = Collections.singletonMap("keys", Arrays.asList(
                new ManagedMediaKey(MediaType.ARTICLE_IMAGE, "a.png"),
                new ManagedMediaKey(MediaType.ATTACHMENT, "b.pdf")
        ));
        String keysSql = normalizeSql(boundSql(MediaMapper.class, "selectByKeysForUpdate", keysParams).getSql());
        assertTrue(keysSql.contains("(media_type = ? AND url_file_name = ?) OR (media_type = ? AND url_file_name = ?)"));
        assertTrue(keysSql.endsWith("ORDER BY id ASC FOR UPDATE"));

        String emptyKeysSql = normalizeSql(boundSql(
                MediaMapper.class, "selectByKeysForUpdate", Collections.singletonMap("keys", Collections.emptyList())
        ).getSql());
        assertTrue(emptyKeysSql.contains("WHERE 1 = 0"));

        Map<String, Object> refsParams = Collections.singletonMap("references", Arrays.asList(
                MediaReference.forArticle(11L, MediaReferenceType.ARTICLE_CONTENT, 5),
                MediaReference.forArticle(12L, MediaReferenceType.ARTICLE_COVER, 5)
        ));
        BoundSql batchRefBound = boundSql(MediaMapper.class, "batchInsertReferences", refsParams);
        assertEquals(8, batchRefBound.getParameterMappings().size());
    }

    private BoundSql boundSql(Class<?> mapperInterface, String methodName, Object parameterObject) {
        MappedStatement statement = configuration.getMappedStatement(mapperInterface.getName() + "." + methodName);
        return statement.getBoundSql(parameterObject);
    }

    private String normalizeSql(String sql) {
        return sql.replaceAll("\\s+", " ").trim();
    }
}
