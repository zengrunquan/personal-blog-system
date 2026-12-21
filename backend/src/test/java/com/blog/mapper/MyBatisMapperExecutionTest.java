package com.blog.mapper;

import com.blog.entity.Article;
import com.blog.entity.Category;
import com.blog.entity.Comment;
import com.blog.entity.User;
import com.blog.media.model.MediaAsset;
import com.blog.media.model.MediaStatus;
import com.blog.media.model.MediaType;
import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import com.github.pagehelper.PageInterceptor;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.exceptions.PersistenceException;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import javax.sql.DataSource;
import java.io.InputStream;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 通过真实 MyBatis {@link SqlSessionFactory} 与动态代理执行 Mapper，
 * 验证 ResultMap 映射、自增主键回填、批删真实行数、Instant/Enum TypeHandler 以及异常透传（D-01）。
 */
class MyBatisMapperExecutionTest {

    private static final List<String> MAPPER_XML_RESOURCES = Arrays.asList(
            "mapper/UserMapper.xml",
            "mapper/CategoryMapper.xml",
            "mapper/ArticleMapper.xml",
            "mapper/CommentMapper.xml",
            "mapper/MediaMapper.xml"
    );

    @Test
    void articleSelectByIdShouldHydrateJoinedAuthorCategoryAndCommentCount() throws Exception {
        Connection connection = mock(Connection.class);
        PreparedStatement statement = mock(PreparedStatement.class);
        ResultSet resultSet = mockResultSet(
                new String[]{
                        "id", "title", "content", "summary", "cover_image",
                        "user_id", "category_id", "view_count", "status",
                        "create_time", "update_time",
                        "author_name", "author_nickname", "author_avatar",
                        "category_name", "comment_count"
                }
        );
        Timestamp created = Timestamp.from(Instant.parse("2026-12-20T08:00:00Z"));
        Timestamp updated = Timestamp.from(Instant.parse("2026-12-21T08:00:00Z"));

        when(connection.prepareStatement(anyString())).thenReturn(statement);
        when(statement.execute()).thenReturn(true);
        when(statement.getResultSet()).thenReturn(resultSet);
        when(statement.getUpdateCount()).thenReturn(-1);
        when(statement.getMoreResults()).thenReturn(false);

        when(resultSet.next()).thenReturn(true, false);
        when(resultSet.getInt("id")).thenReturn(15);
        when(resultSet.getString("title")).thenReturn("MyBatis 多表关联实战");
        when(resultSet.getString("content")).thenReturn("<p>正文</p>");
        when(resultSet.getString("summary")).thenReturn("摘要");
        when(resultSet.getString("cover_image")).thenReturn("/uploads/images/cover.png");
        when(resultSet.getInt("user_id")).thenReturn(2);
        when(resultSet.getInt("category_id")).thenReturn(4);
        when(resultSet.getInt("view_count")).thenReturn(99);
        when(resultSet.getInt("status")).thenReturn(1);
        when(resultSet.getTimestamp("create_time")).thenReturn(created);
        when(resultSet.getTimestamp("update_time")).thenReturn(updated);
        when(resultSet.getString("author_name")).thenReturn("zhangsan");
        when(resultSet.getString("author_nickname")).thenReturn("张三");
        when(resultSet.getString("author_avatar")).thenReturn("/uploads/avatars/a.png");
        when(resultSet.getString("category_name")).thenReturn("项目实战");
        when(resultSet.getInt("comment_count")).thenReturn(6);

        try (SqlSession session = createSessionFactory(connection).openSession()) {
            ArticleMapper mapper = session.getMapper(ArticleMapper.class);
            Article article = mapper.selectById(15);

            assertNotNull(article);
            assertEquals(15, article.getId());
            assertEquals("MyBatis 多表关联实战", article.getTitle());
            assertEquals("zhangsan", article.getAuthorName());
            assertEquals("张三", article.getAuthorNickname());
            assertEquals("/uploads/avatars/a.png", article.getAuthorAvatar());
            assertEquals("项目实战", article.getCategoryName());
            assertEquals(6, article.getCommentCount());
            verify(statement).setInt(1, 15);
        }
    }

    @Test
    void articleDeleteByIdsShouldReturnRealAffectedRowCountInsteadOfInputLength() throws Exception {
        Connection connection = mock(Connection.class);
        PreparedStatement statement = mock(PreparedStatement.class);

        when(connection.prepareStatement(anyString())).thenReturn(statement);
        when(statement.execute()).thenReturn(false);
        // 模拟传入 3 个 ID，但数据库中实际仅存在 2 条并被删除（修复 10.16）
        when(statement.getUpdateCount()).thenReturn(2);

        try (SqlSession session = createSessionFactory(connection).openSession()) {
            ArticleMapper mapper = session.getMapper(ArticleMapper.class);
            int deleted = mapper.deleteByIds(Arrays.asList(10, 20, 999));

            assertEquals(2, deleted);
            verify(statement).setInt(1, 10);
            verify(statement).setInt(2, 20);
            verify(statement).setInt(3, 999);
        }
    }

    @Test
    void categoryWithPublishedCountShouldHydrateZeroCountForDraftOnlyCategory() throws Exception {
        Connection connection = mock(Connection.class);
        PreparedStatement statement = mock(PreparedStatement.class);
        ResultSet resultSet = mockResultSet(
                new String[]{"id", "name", "description", "sort_order", "create_time", "article_count"}
        );

        when(connection.prepareStatement(anyString())).thenReturn(statement);
        when(statement.execute()).thenReturn(true);
        when(statement.getResultSet()).thenReturn(resultSet);
        when(statement.getUpdateCount()).thenReturn(-1);
        when(statement.getMoreResults()).thenReturn(false);

        when(resultSet.next()).thenReturn(true, false);
        when(resultSet.getInt("id")).thenReturn(5);
        when(resultSet.getString("name")).thenReturn("草稿分类");
        when(resultSet.getString("description")).thenReturn("仅包含草稿");
        when(resultSet.getInt("sort_order")).thenReturn(2);
        when(resultSet.getTimestamp("create_time")).thenReturn(Timestamp.from(Instant.parse("2026-12-20T00:00:00Z")));
        when(resultSet.getInt("article_count")).thenReturn(0);

        try (SqlSession session = createSessionFactory(connection).openSession()) {
            CategoryMapper mapper = session.getMapper(CategoryMapper.class);
            List<Category> categories = mapper.selectAllWithPublishedArticleCount();

            assertEquals(1, categories.size());
            assertEquals("草稿分类", categories.get(0).getName());
            assertEquals(0, categories.get(0).getArticleCount());
        }
    }

    @Test
    void commentSelectByArticleIdShouldHydrateJoinedUserFields() throws Exception {
        Connection connection = mock(Connection.class);
        PreparedStatement statement = mock(PreparedStatement.class);
        ResultSet resultSet = mockResultSet(
                new String[]{"id", "content", "user_id", "article_id", "create_time",
                        "username", "user_nickname", "user_avatar"}
        );

        when(connection.prepareStatement(anyString())).thenReturn(statement);
        when(statement.execute()).thenReturn(true);
        when(statement.getResultSet()).thenReturn(resultSet);
        when(statement.getUpdateCount()).thenReturn(-1);
        when(statement.getMoreResults()).thenReturn(false);

        when(resultSet.next()).thenReturn(true, false);
        when(resultSet.getInt("id")).thenReturn(8);
        when(resultSet.getString("content")).thenReturn("很有帮助！");
        when(resultSet.getInt("user_id")).thenReturn(3);
        when(resultSet.getInt("article_id")).thenReturn(15);
        when(resultSet.getTimestamp("create_time")).thenReturn(Timestamp.from(Instant.parse("2026-12-21T01:00:00Z")));
        when(resultSet.getString("username")).thenReturn("lisi");
        when(resultSet.getString("user_nickname")).thenReturn("李四");
        when(resultSet.getString("user_avatar")).thenReturn("/uploads/avatars/lisi.png");

        try (SqlSession session = createSessionFactory(connection).openSession()) {
            CommentMapper mapper = session.getMapper(CommentMapper.class);
            List<Comment> comments = mapper.selectByArticleId(15);

            assertEquals(1, comments.size());
            assertEquals("lisi", comments.get(0).getUsername());
            assertEquals("李四", comments.get(0).getUserNickname());
            assertEquals("/uploads/avatars/lisi.png", comments.get(0).getUserAvatar());
        }
    }

    @Test
    void userInsertShouldPopulateGeneratedKeyAndSelectShouldHydrateAuthVersion() throws Exception {
        Connection connection = mock(Connection.class);
        PreparedStatement insertStmt = mock(PreparedStatement.class);
        ResultSet generatedKeys = mockResultSet(new String[]{"GENERATED_KEY"});
        PreparedStatement selectStmt = mock(PreparedStatement.class);
        ResultSet userRow = mockResultSet(
                new String[]{
                        "id", "username", "password", "nickname", "email", "avatar", "bio",
                        "role", "status", "auth_version", "create_time", "update_time"
                }
        );

        when(connection.prepareStatement(anyString(), eq(Statement.RETURN_GENERATED_KEYS)))
                .thenReturn(insertStmt);
        when(insertStmt.execute()).thenReturn(false);
        when(insertStmt.getUpdateCount()).thenReturn(1);
        when(insertStmt.getGeneratedKeys()).thenReturn(generatedKeys);
        when(generatedKeys.next()).thenReturn(true, false);
        when(generatedKeys.getInt(1)).thenReturn(31);

        when(connection.prepareStatement(anyString())).thenReturn(selectStmt);
        when(selectStmt.execute()).thenReturn(true);
        when(selectStmt.getResultSet()).thenReturn(userRow);
        when(selectStmt.getUpdateCount()).thenReturn(-1);
        when(selectStmt.getMoreResults()).thenReturn(false);
        when(userRow.next()).thenReturn(true, false);
        when(userRow.getInt("id")).thenReturn(31);
        when(userRow.getString("username")).thenReturn("tester");
        when(userRow.getString("password")).thenReturn("$2a$12$hash");
        when(userRow.getString("nickname")).thenReturn("测试用户");
        when(userRow.getInt("role")).thenReturn(0);
        when(userRow.getInt("status")).thenReturn(1);
        when(userRow.getLong("auth_version")).thenReturn(4L);

        try (SqlSession session = createSessionFactory(connection).openSession()) {
            UserMapper mapper = session.getMapper(UserMapper.class);
            User newUser = new User("tester", "$2a$12$hash", "测试用户", "tester@example.com");
            int rows = mapper.insert(newUser);
            assertEquals(1, rows);
            assertEquals(31, newUser.getId());

            User loaded = mapper.selectById(31);
            assertNotNull(loaded);
            assertEquals(4L, loaded.getAuthVersion());
        }
    }

    @Test
    void mediaMapperShouldBindInstantAndEnumTypeHandlersAndHydrateMediaAsset() throws Exception {
        Connection connection = mock(Connection.class);
        PreparedStatement insertStmt = mock(PreparedStatement.class);
        ResultSet generatedKeys = mockResultSet(new String[]{"GENERATED_KEY"});
        PreparedStatement selectStmt = mock(PreparedStatement.class);
        ResultSet mediaRow = mockResultSet(
                new String[]{
                        "id", "media_type", "storage_name", "url_file_name", "original_name",
                        "content_type", "size_bytes", "sha256", "uploaded_by", "status",
                        "delete_after", "claim_token", "claimed_at", "delete_attempts",
                        "last_error", "create_time", "update_time"
                }
        );

        Instant deleteAfter = Instant.parse("2026-12-22T00:00:00Z");
        Instant now = Instant.parse("2026-12-22T01:00:00Z");

        when(connection.prepareStatement(anyString(), eq(Statement.RETURN_GENERATED_KEYS)))
                .thenReturn(insertStmt);
        when(insertStmt.execute()).thenReturn(false);
        when(insertStmt.getUpdateCount()).thenReturn(1);
        when(insertStmt.getGeneratedKeys()).thenReturn(generatedKeys);
        when(generatedKeys.next()).thenReturn(true, false);
        when(generatedKeys.getLong(1)).thenReturn(88L);

        when(connection.prepareStatement(anyString())).thenReturn(selectStmt);
        when(selectStmt.execute()).thenReturn(true);
        when(selectStmt.getResultSet()).thenReturn(mediaRow);
        when(selectStmt.getUpdateCount()).thenReturn(-1);
        when(selectStmt.getMoreResults()).thenReturn(false);
        when(mediaRow.next()).thenReturn(true, false);
        when(mediaRow.getLong("id")).thenReturn(88L);
        when(mediaRow.getString("media_type")).thenReturn("ARTICLE_IMAGE");
        when(mediaRow.getString("storage_name")).thenReturn("image_demo.png");
        when(mediaRow.getString("url_file_name")).thenReturn("demo.png");
        when(mediaRow.getString("original_name")).thenReturn("示意图.png");
        when(mediaRow.getString("content_type")).thenReturn("image/png");
        when(mediaRow.getLong("size_bytes")).thenReturn(4096L);
        when(mediaRow.getString("sha256")).thenReturn("abc123");
        when(mediaRow.getInt("uploaded_by")).thenReturn(2);
        when(mediaRow.getString("status")).thenReturn("DELETE_FAILED");
        when(mediaRow.getTimestamp("delete_after")).thenReturn(Timestamp.from(deleteAfter));
        when(mediaRow.getString("claim_token")).thenReturn(null);
        when(mediaRow.getTimestamp("claimed_at")).thenReturn(null);
        when(mediaRow.getInt("delete_attempts")).thenReturn(1);
        when(mediaRow.getString("last_error")).thenReturn("清理认领超时，已转入删除隔离重试状态");
        when(mediaRow.getTimestamp("create_time")).thenReturn(Timestamp.from(deleteAfter));
        when(mediaRow.getTimestamp("update_time")).thenReturn(Timestamp.from(now));

        try (SqlSession session = createSessionFactory(connection).openSession()) {
            MediaMapper mapper = session.getMapper(MediaMapper.class);

            MediaAsset asset = new MediaAsset();
            asset.setMediaType(MediaType.ARTICLE_IMAGE);
            asset.setStorageName("image_demo.png");
            asset.setUrlFileName("demo.png");
            asset.setOriginalName("示意图.png");
            asset.setContentType("image/png");
            asset.setSizeBytes(4096L);
            asset.setSha256("abc123");
            asset.setUploadedBy(2);
            asset.setStatus(MediaStatus.TEMP);
            asset.setDeleteAfter(deleteAfter);
            asset.setClaimToken(null);
            asset.setClaimedAt(null);
            asset.setDeleteAttempts(0);
            asset.setLastError(null);

            assertEquals(1, mapper.insertAsset(asset));
            assertEquals(88L, asset.getId());
            verify(insertStmt).setString(1, "ARTICLE_IMAGE");
            verify(insertStmt).setString(9, "TEMP");
            verify(insertStmt).setTimestamp(10, Timestamp.from(deleteAfter));
            verify(insertStmt).setNull(12, Types.TIMESTAMP);

            MediaAsset due = mapper.selectNextDueAssetForUpdate(now);
            assertNotNull(due);
            assertEquals(88L, due.getId());
            assertEquals(MediaType.ARTICLE_IMAGE, due.getMediaType());
            assertEquals(MediaStatus.DELETE_FAILED, due.getStatus());
            assertEquals(deleteAfter, due.getDeleteAfter());
            assertNull(due.getClaimedAt());
            assertEquals("示意图.png", due.getOriginalName());
            verify(selectStmt).setTimestamp(1, Timestamp.from(now));
        }
    }

    @Test
    void databaseFailuresShouldPropagateAsPersistenceExceptionInsteadOfSwallowing() throws Exception {
        Connection connection = mock(Connection.class);
        PreparedStatement statement = mock(PreparedStatement.class);

        when(connection.prepareStatement(anyString())).thenReturn(statement);
        when(statement.execute()).thenThrow(new SQLException("database connection lost"));

        try (SqlSession session = createSessionFactory(connection).openSession()) {
            UserMapper userMapper = session.getMapper(UserMapper.class);
            ArticleMapper articleMapper = session.getMapper(ArticleMapper.class);
            MediaMapper mediaMapper = session.getMapper(MediaMapper.class);

            PersistenceException userEx = assertThrows(
                    PersistenceException.class,
                    () -> userMapper.selectById(1)
            );
            assertTrue(userEx.getCause() instanceof SQLException);

            PersistenceException articleEx = assertThrows(
                    PersistenceException.class,
                    () -> articleMapper.selectByCondition(1, null, null, null, null, null)
            );
            assertTrue(articleEx.getCause() instanceof SQLException);

            PersistenceException mediaEx = assertThrows(
                    PersistenceException.class,
                    () -> mediaMapper.selectOriginalName(MediaType.ATTACHMENT, "demo.pdf")
            );
            assertTrue(mediaEx.getCause() instanceof SQLException);
        }
    }

    @Test
    void pageHelperShouldRewriteCombinedArticleQueryWithSubqueryAndWhitelistSort() throws Exception {
        Connection connection = mock(Connection.class);
        PreparedStatement countStmt = mock(PreparedStatement.class);
        ResultSet countRs = mockResultSet(new String[]{"total"});
        PreparedStatement pageStmt = mock(PreparedStatement.class);
        ResultSet pageRs = mockResultSet(
                new String[]{
                        "id", "title", "content", "summary", "cover_image",
                        "user_id", "category_id", "view_count", "status",
                        "create_time", "update_time",
                        "author_name", "author_nickname", "author_avatar",
                        "category_name", "comment_count"
                }
        );

        when(connection.prepareStatement(anyString())).thenReturn(countStmt, pageStmt);
        when(countStmt.execute()).thenReturn(true);
        when(countStmt.getResultSet()).thenReturn(countRs);
        when(countStmt.getUpdateCount()).thenReturn(-1);
        when(countStmt.getMoreResults()).thenReturn(false);
        when(countRs.next()).thenReturn(true, false);
        when(countRs.getLong(1)).thenReturn(25L);
        when(countRs.getLong("total")).thenReturn(25L);

        when(pageStmt.execute()).thenReturn(true);
        when(pageStmt.getResultSet()).thenReturn(pageRs);
        when(pageStmt.getUpdateCount()).thenReturn(-1);
        when(pageStmt.getMoreResults()).thenReturn(false);
        when(pageRs.next()).thenReturn(true, false);
        when(pageRs.getInt("id")).thenReturn(9);
        when(pageRs.getString("title")).thenReturn("SpringBoot 分页验证");
        when(pageRs.getInt("status")).thenReturn(1);
        when(pageRs.getInt("comment_count")).thenReturn(4);

        try (SqlSession session = createSessionFactoryWithPageHelper(connection).openSession()) {
            ArticleMapper mapper = session.getMapper(ArticleMapper.class);
            PageHelper.startPage(2, 8);
            List<Article> list = mapper.selectByCondition(1, 3, null, "Spring", "commentCount", "desc");
            PageInfo<Article> pageInfo = new PageInfo<>(list);

            assertEquals(25L, pageInfo.getTotal());
            assertEquals(2, pageInfo.getPageNum());
            assertEquals(8, pageInfo.getPageSize());
            assertEquals(4, pageInfo.getPages());
            assertEquals(1, pageInfo.getList().size());
            assertEquals("SpringBoot 分页验证", pageInfo.getList().get(0).getTitle());

            ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
            verify(connection, times(2)).prepareStatement(sqlCaptor.capture());
            String countSql = sqlCaptor.getAllValues().get(0).replaceAll("\\s+", " ");
            String pagedSql = sqlCaptor.getAllValues().get(1).replaceAll("\\s+", " ");
            assertTrue(countSql.toLowerCase().contains("select count(0)"), countSql);
            assertTrue(countSql.contains("a.status = ?"), countSql);
            assertTrue(countSql.contains("a.category_id = ?"), countSql);
            assertTrue(pagedSql.contains("ORDER BY comment_count DESC , a.id DESC"), pagedSql);
            assertTrue(pagedSql.toUpperCase().contains("LIMIT ?, ?"), pagedSql);
        } finally {
            PageHelper.clearPage();
        }
    }

    private SqlSessionFactory createSessionFactory(Connection connection) throws Exception {
        return buildSessionFactory(connection, false);
    }

    private SqlSessionFactory createSessionFactoryWithPageHelper(Connection connection) throws Exception {
        return buildSessionFactory(connection, true);
    }

    private SqlSessionFactory buildSessionFactory(Connection connection, boolean enablePageHelper) throws Exception {
        DataSource dataSource = mock(DataSource.class);
        when(dataSource.getConnection()).thenReturn(connection);

        Configuration config = new Configuration(new Environment(
                "test",
                new JdbcTransactionFactory(),
                dataSource
        ));
        config.setMapUnderscoreToCamelCase(true);
        config.getTypeAliasRegistry().registerAliases("com.blog.entity");
        config.getTypeAliasRegistry().registerAliases("com.blog.media.model");

        if (enablePageHelper) {
            PageInterceptor interceptor = new PageInterceptor();
            Properties props = new Properties();
            props.setProperty("helperDialect", "mysql");
            props.setProperty("reasonable", "false");
            props.setProperty("params", "count=countSql");
            interceptor.setProperties(props);
            config.addInterceptor(interceptor);
        }

        for (String resource : MAPPER_XML_RESOURCES) {
            try (InputStream inputStream = Resources.getResourceAsStream(resource)) {
                XMLMapperBuilder builder = new XMLMapperBuilder(
                        inputStream,
                        config,
                        resource,
                        config.getSqlFragments()
                );
                builder.parse();
            }
        }
        return new SqlSessionFactoryBuilder().build(config);
    }

    private ResultSet mockResultSet(String[] columns) throws SQLException {
        ResultSet resultSet = mock(ResultSet.class);
        ResultSetMetaData metaData = mock(ResultSetMetaData.class);
        when(resultSet.getMetaData()).thenReturn(metaData);
        when(metaData.getColumnCount()).thenReturn(columns.length);
        for (int i = 0; i < columns.length; i++) {
            int colIndex = i + 1;
            when(metaData.getColumnLabel(colIndex)).thenReturn(columns[i]);
            when(metaData.getColumnName(colIndex)).thenReturn(columns[i]);
            when(metaData.getColumnType(colIndex)).thenReturn(Types.VARCHAR);
        }
        when(resultSet.wasNull()).thenReturn(false);
        return resultSet;
    }
}
