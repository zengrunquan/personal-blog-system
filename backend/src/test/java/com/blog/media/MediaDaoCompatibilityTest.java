package com.blog.media;

import com.blog.mapper.MediaMapper;
import com.blog.media.model.MediaAsset;
import com.blog.media.service.MediaCleanupTransactionServiceImpl;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.Test;

import javax.sql.DataSource;
import java.io.InputStream;
import java.io.PrintWriter;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.util.Optional;
import java.util.Properties;
import java.util.logging.Logger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

/**
 * 显式启用后使用连接私有临时表验证 MyBatis MediaMapper 在真实 MySQL/MariaDB 下的行锁认领与回滚兼容性。
 */
public class MediaDaoCompatibilityTest {

    @Test
    public void realServerShouldClaimOnlyDueUnreferencedAssetAndRollback() throws Exception {
        assumeTrue(Boolean.getBoolean("blog.test.media.database"));
        Properties config = new Properties();
        try (InputStream input = getClass().getResourceAsStream("/db.properties")) {
            config.load(input);
        }
        try (Connection connection = DriverManager.getConnection(
                config.getProperty("druid.url"),
                config.getProperty("druid.username"),
                config.getProperty("druid.password")
        );
             Statement sql = connection.createStatement()) {
            System.out.println("[DEBUG] " + Instant.now() + " [MediaDaoCompatibilityTest] server="
                    + connection.getMetaData().getDatabaseProductVersion());
            // 临时表遮蔽同名业务表，连接关闭后由数据库自动回收。
            sql.execute("CREATE TEMPORARY TABLE test_media_asset LIKE media_asset");
            sql.execute("CREATE TEMPORARY TABLE test_media_reference LIKE media_reference");
            sql.execute("ALTER TABLE test_media_asset RENAME TO media_asset");
            sql.execute("ALTER TABLE test_media_reference RENAME TO media_reference");
            sql.executeUpdate("INSERT INTO media_asset (id, media_type, storage_name, url_file_name, "
                    + "original_name, status, delete_after, delete_attempts) VALUES "
                    + "(1,'ARTICLE_IMAGE','test1.png','test1.png','test1.png','TEMP','2020-01-01',0),"
                    + "(2,'ARTICLE_IMAGE','test2.png','test2.png','test2.png','TEMP','2020-01-01',0),"
                    + "(3,'ARTICLE_IMAGE','test3.png','test3.png','test3.png','TEMP','2099-01-01',0)");
            sql.executeUpdate("INSERT INTO media_reference(media_id,reference_type,article_id) "
                    + "VALUES (1,'ARTICLE_CONTENT',1)");
            connection.setAutoCommit(false);

            SqlSessionFactory sessionFactory = buildMediaSqlSessionFactory(connection);
            try (SqlSession session = sessionFactory.openSession(connection)) {
                MediaMapper mapper = session.getMapper(MediaMapper.class);
                MediaCleanupTransactionServiceImpl txService = new MediaCleanupTransactionServiceImpl(mapper);
                Instant now = Instant.parse("2026-09-07T00:00:00Z");
                Optional<MediaAsset> claimed = txService.claimNextDueAsset("test-claim", now);
                assertTrue("未认领到期资产", claimed.isPresent());
                assertEquals(Long.valueOf(2), claimed.get().getId());
                assertFalse(txService.claimNextDueAsset("another-claim", now).isPresent());
            }
            connection.rollback();
            try (ResultSet rows = sql.executeQuery(
                    "SELECT status,claim_token,delete_attempts FROM media_asset WHERE id=2")) {
                assertTrue(rows.next());
                assertEquals("TEMP", rows.getString(1));
                assertNull(rows.getString(2));
                assertEquals(0, rows.getInt(3));
            }
        }
    }

    private SqlSessionFactory buildMediaSqlSessionFactory(Connection connection) throws Exception {
        DataSource singleConnectionDataSource = new DataSource() {
            @Override
            public Connection getConnection() { return connection; }
            @Override
            public Connection getConnection(String username, String password) { return connection; }
            @Override
            public PrintWriter getLogWriter() { return null; }
            @Override
            public void setLogWriter(PrintWriter out) {}
            @Override
            public void setLoginTimeout(int seconds) {}
            @Override
            public int getLoginTimeout() { return 0; }
            @Override
            public Logger getParentLogger() { return Logger.getGlobal(); }
            @Override
            public <T> T unwrap(Class<T> iface) { throw new UnsupportedOperationException(); }
            @Override
            public boolean isWrapperFor(Class<?> iface) { return false; }
        };
        Configuration configuration = new Configuration(
                new Environment("compat-test", new JdbcTransactionFactory(), singleConnectionDataSource)
        );
        configuration.setMapUnderscoreToCamelCase(true);
        try (InputStream xml = getClass().getResourceAsStream("/mapper/MediaMapper.xml")) {
            new XMLMapperBuilder(xml, configuration, "mapper/MediaMapper.xml",
                    configuration.getSqlFragments()).parse();
        }
        return new SqlSessionFactoryBuilder().build(configuration);
    }
}
