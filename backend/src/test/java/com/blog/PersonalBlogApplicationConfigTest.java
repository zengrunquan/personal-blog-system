package com.blog;

import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 阶段 1 SpringBoot 骨架与多环境外部化配置验收测试。
 */
class PersonalBlogApplicationConfigTest {

    @Test
    void applicationClassShouldDeclareSpringBootAndMyBatisAnnotations() {
        assertNotNull(PersonalBlogApplication.class.getAnnotation(SpringBootApplication.class));
        assertNotNull(PersonalBlogApplication.class.getAnnotation(EnableScheduling.class));
        MapperScan mapperScan = PersonalBlogApplication.class.getAnnotation(MapperScan.class);
        assertNotNull(mapperScan);
        assertArrayEquals(new String[]{"com.blog.mapper"}, mapperScan.value());
    }

    @Test
    void applicationYmlProfilesShouldExternalizeSecretsAndConfigureMyBatis() throws Exception {
        Path resourcesDir = Paths.get("src", "main", "resources");
        Path mainYml = resourcesDir.resolve("application.yml");
        Path devYml = resourcesDir.resolve("application-dev.yml");
        Path prodYml = resourcesDir.resolve("application-prod.yml");

        assertTrue(Files.isRegularFile(mainYml));
        assertTrue(Files.isRegularFile(devYml));
        assertTrue(Files.isRegularFile(prodYml));

        String content = Files.readString(mainYml);
        assertTrue(content.contains("password: ${DB_PASSWORD:}"),
                "数据库密码必须使用环境变量外部化，不得硬编码明文");
        assertTrue(content.contains("map-underscore-to-camel-case: true"));
        assertTrue(content.contains("mapper-locations: classpath:mapper/*.xml"));
        assertTrue(content.contains("cleanup-enabled: ${BLOG_MEDIA_CLEANUP_ENABLED:false}"),
                "媒体后台清理器默认必须关闭");
        assertFalse(content.contains("123456"), "配置中不得出现明文弱密码");
    }

    @Test
    void legacyMd5AndWebXmlShouldBeRemoved() {
        assertFalse(Files.exists(Paths.get("src", "main", "java", "com", "blog", "util", "MD5Util.java")));
        assertFalse(Files.exists(Paths.get("src", "main", "java", "com", "blog", "util", "MD5Util.class")));
        assertFalse(Files.exists(Paths.get("src", "main", "webapp", "WEB-INF", "web.xml")));
        assertFalse(Files.exists(Paths.get("..", "init-database.sql")));
        assertTrue(Files.isRegularFile(Paths.get("..", "database.sql")));
    }
}
