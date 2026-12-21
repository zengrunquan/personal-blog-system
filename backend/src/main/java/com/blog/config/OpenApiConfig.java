package com.blog.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * SpringDoc OpenAPI / Swagger UI 接口文档配置。
 * <p>
 * 声明全局 JWT Bearer 安全方案，便于评审与联调时在 Swagger UI 中一键粘贴令牌测试受保护接口。
 */
@Configuration
public class OpenApiConfig {

    /** OpenAPI 安全方案名称 */
    public static final String BEARER_SCHEME_NAME = "BearerAuth";

    /**
     * 构建个人博客系统 OpenAPI 3.0 文档元数据与 JWT Bearer 鉴权定义。
     *
     * @return {@link OpenAPI} 配置对象
     */
    @Bean
    public OpenAPI personalBlogOpenAPI() {
        SecurityScheme bearerScheme = new SecurityScheme()
                .name(BEARER_SCHEME_NAME)
                .type(SecurityScheme.Type.HTTP)
                .scheme("bearer")
                .bearerFormat("JWT")
                .description("登录后获取的 JWT 访问令牌（Swagger UI 会自动添加 Bearer 前缀）");

        return new OpenAPI()
                .info(new Info()
                        .title("个人博客系统 RESTful API")
                        .version("2.0.0")
                        .description("基于 SpringBoot 2.7 + MyBatis + Vue 3 的前后端分离个人博客系统后端接口文档。")
                        .contact(new Contact().name("曾润权 (231124081)")))
                .components(new Components().addSecuritySchemes(BEARER_SCHEME_NAME, bearerScheme))
                .addSecurityItem(new SecurityRequirement().addList(BEARER_SCHEME_NAME));
    }
}
