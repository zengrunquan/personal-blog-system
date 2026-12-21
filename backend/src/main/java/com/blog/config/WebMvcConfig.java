package com.blog.config;

import com.blog.filter.RequestLoggingFilter;
import com.blog.interceptor.AuthInterceptor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Spring MVC 综合配置类。
 * <p>
 * 负责注册 JWT 认证与权限拦截器 {@link AuthInterceptor}、配置严格白名单 CORS 策略（禁用通配符 {@code *}，
 * 显式暴露 {@code Content-Disposition} 供前端 Blob 附件与报表下载），并通过 {@link FilterRegistrationBean}
 * 注册请求日志过滤器 {@link RequestLoggingFilter}。
 */
@Configuration
public class WebMvcConfig implements WebMvcConfigurer {

    private static final Logger LOGGER = LoggerFactory.getLogger(WebMvcConfig.class);

    private final AuthInterceptor authInterceptor;
    private final List<String> allowedOrigins;

    @Autowired
    public WebMvcConfig(
            AuthInterceptor authInterceptor,
            @Value("${blog.cors.allowed-origins:http://localhost:5173,http://127.0.0.1:5173,http://localhost:80,http://localhost}")
            String allowedOriginsProperty
    ) {
        this.authInterceptor = Objects.requireNonNull(authInterceptor, "authInterceptor 不能为空");
        this.allowedOrigins = parseAllowedOrigins(allowedOriginsProperty);
        LOGGER.info("[WebMvcConfig] CORS 白名单初始化完成，allowedOrigins={}", this.allowedOrigins);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // 登录、注册与用户名唯一性检查完全公开；其余 /api/** 均进入 AuthInterceptor，
        // 公开读接口与 /api/auth/session 在拦截器内支持可选 Bearer 解析与失效访客降级。
        registry.addInterceptor(authInterceptor)
                .addPathPatterns("/api/**")
                .excludePathPatterns(
                        "/api/auth/login",
                        "/api/auth/register",
                        "/api/auth/check-username"
                );
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/**")
                .allowedOrigins(allowedOrigins.toArray(new String[0]))
                .allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
                .allowedHeaders("Authorization", "Content-Type", "Accept", "X-Requested-With",
                        RequestLoggingFilter.REQUEST_ID_HEADER)
                .exposedHeaders("Content-Disposition", RequestLoggingFilter.REQUEST_ID_HEADER)
                .allowCredentials(true)
                .maxAge(3600L);
    }

    /**
     * 通过 {@link FilterRegistrationBean} 注册全局 HTTP 请求日志过滤器。
     *
     * @return 过滤器注册 Bean
     */
    @Bean
    public FilterRegistrationBean<RequestLoggingFilter> requestLoggingFilterRegistration() {
        FilterRegistrationBean<RequestLoggingFilter> registration = new FilterRegistrationBean<>();
        registration.setFilter(new RequestLoggingFilter());
        registration.setName("requestLoggingFilter");
        registration.addUrlPatterns("/*");
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
        return registration;
    }

    /**
     * 获取当前生效的不可变 CORS 允许源白名单。
     *
     * @return 允许源列表
     */
    public List<String> getAllowedOrigins() {
        return allowedOrigins;
    }

    private static List<String> parseAllowedOrigins(String rawProperty) {
        if (rawProperty == null || rawProperty.isBlank()) {
            throw new IllegalArgumentException("blog.cors.allowed-origins 不能为空");
        }
        String[] segments = rawProperty.split(",");
        List<String> origins = new ArrayList<>();
        for (String segment : segments) {
            String trimmed = segment.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            if ("*".equals(trimmed) || trimmed.contains("*")) {
                throw new IllegalArgumentException("CORS 白名单禁止使用通配符 *，非法配置=" + trimmed);
            }
            origins.add(trimmed);
        }
        if (origins.isEmpty()) {
            throw new IllegalArgumentException("blog.cors.allowed-origins 至少需要配置一个合法源地址");
        }
        return Collections.unmodifiableList(origins);
    }
}
