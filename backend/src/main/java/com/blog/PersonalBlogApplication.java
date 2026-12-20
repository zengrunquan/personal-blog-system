package com.blog;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 个人博客系统 SpringBoot 启动类。
 * <p>
 * 采用前后端分离架构，后端仅提供 RESTful JSON API 与媒体文件流接口。
 */
@SpringBootApplication
@MapperScan("com.blog.mapper")
@EnableScheduling
public class PersonalBlogApplication {

    /**
     * 应用入口方法。
     *
     * @param args 命令行启动参数
     */
    public static void main(String[] args) {
        SpringApplication.run(PersonalBlogApplication.class, args);
    }
}
