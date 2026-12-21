package com.blog.config;

import com.blog.api.response.ApiResponse;
import com.blog.api.security.CurrentPrincipal;
import com.blog.common.ErrorCode;
import com.blog.entity.User;
import com.blog.exception.BusinessException;
import com.blog.exception.GlobalExceptionHandler;
import com.blog.filter.RequestLoggingFilter;
import com.blog.interceptor.AuthInterceptor;
import com.blog.security.JwtTokenProvider;
import com.blog.service.TokenBlacklistService;
import com.blog.service.UserService;
import com.blog.service.impl.TokenBlacklistServiceImpl;
import com.blog.util.PaginationValidator;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.apache.ibatis.exceptions.PersistenceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.Ordered;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.annotation.Validated;
import org.springframework.validation.beanvalidation.MethodValidationPostProcessor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import javax.servlet.http.HttpServletRequest;
import javax.validation.Valid;
import javax.validation.constraints.Email;
import javax.validation.constraints.Min;
import javax.validation.constraints.NotBlank;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 阶段 4 Spring MVC 安全、日志过滤器、CORS 白名单、全局异常处理与 OpenAPI 集成测试。
 */
@SpringJUnitWebConfig(classes = Stage4WebSecurityAndMvcIntegrationTest.TestWebConfig.class)
@TestPropertySource(properties = {
        "blog.jwt.secret=stage4-mvc-integration-test-jwt-secret-key-2026-32bytes",
        "blog.jwt.expire-seconds=3600",
        "blog.cors.allowed-origins=http://localhost:5173,http://127.0.0.1:5173"
})
class Stage4WebSecurityAndMvcIntegrationTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private FilterRegistrationBean<RequestLoggingFilter> requestLoggingFilterRegistration;

    @Autowired
    private WebMvcConfig webMvcConfig;

    @Autowired
    private OpenAPI openAPI;

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    @Autowired
    private TokenBlacklistService tokenBlacklistService;

    @Autowired
    private UserService userService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        reset(userService);
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .addFilters(requestLoggingFilterRegistration.getFilter())
                .build();
    }

    @Test
    void filterRegistrationCorsWhitelistAndOpenApiConfigShouldBeProperlyConfigured() throws Exception {
        assertNotNull(requestLoggingFilterRegistration.getFilter());
        assertEquals(Ordered.HIGHEST_PRECEDENCE + 10, requestLoggingFilterRegistration.getOrder());
        assertTrue(requestLoggingFilterRegistration.getUrlPatterns().contains("/*"));

        // CORS 白名单拒绝通配符 *
        assertThrows(IllegalArgumentException.class,
                () -> new WebMvcConfig(mock(AuthInterceptor.class), "*"));
        assertThrows(IllegalArgumentException.class,
                () -> new WebMvcConfig(mock(AuthInterceptor.class), "http://localhost:5173,*"));
        assertEquals(2, webMvcConfig.getAllowedOrigins().size());

        // 白名单源预检成功并暴露 Content-Disposition 与 X-Request-Id
        mockMvc.perform(options("/api/me/probe")
                        .header(HttpHeaders.ORIGIN, "http://localhost:5173")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "Authorization"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:5173"))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS,
                        containsString("Content-Disposition")))
                .andExpect(header().exists(RequestLoggingFilter.REQUEST_ID_HEADER));

        // 非白名单源被拒绝，绝不返回 Access-Control-Allow-Origin
        mockMvc.perform(options("/api/me/probe")
                        .header(HttpHeaders.ORIGIN, "https://evil.example.com")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));

        // OpenAPI Bearer JWT 安全方案检查
        assertNotNull(openAPI.getInfo());
        assertEquals("个人博客系统 RESTful API", openAPI.getInfo().getTitle());
        SecurityScheme scheme = openAPI.getComponents()
                .getSecuritySchemes()
                .get(OpenApiConfig.BEARER_SCHEME_NAME);
        assertNotNull(scheme);
        assertEquals(SecurityScheme.Type.HTTP, scheme.getType());
        assertEquals("bearer", scheme.getScheme());
        assertEquals("JWT", scheme.getBearerFormat());
        assertFalse(openAPI.getSecurity().isEmpty());
    }

    @Test
    void jwtInterceptorShouldProtectUserAdminAndBlacklistFlowsThroughMockMvc() throws Exception {
        User normalUser = activeUser(7, "writer", "普通作者", 0, 3L);
        User adminUser = activeUser(1, "admin", "系统管理员", 1, 2L);
        String userToken = jwtTokenProvider.generateToken(normalUser);
        String adminToken = jwtTokenProvider.generateToken(adminUser);

        when(userService.findForSession(7)).thenReturn(normalUser);
        when(userService.findForSession(1)).thenReturn(adminUser);

        // 放行排除路径
        mockMvc.perform(get("/api/auth/check-username").param("username", "writer"))
                .andExpect(status().isOk())
                .andExpect(header().exists(RequestLoggingFilter.REQUEST_ID_HEADER))
                .andExpect(jsonPath("$.success").value(true));

        // 匿名访问受保护接口 -> 401
        mockMvc.perform(get("/api/me/probe"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"));

        // 普通用户访问个人接口 -> 200；访问后台接口 -> 403
        mockMvc.perform(get("/api/me/probe")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nickname").value("普通作者"));

        mockMvc.perform(get("/api/admin/probe")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("ADMIN_REQUIRED"));

        // 管理员访问后台接口 -> 200
        mockMvc.perform(get("/api/admin/probe")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.role").value(1));

        // 注销加入黑名单后同令牌立即 401
        tokenBlacklistService.blacklist(userToken, Duration.ofMinutes(10));
        mockMvc.perform(get("/api/me/probe")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"));

        // 草稿可见性链路：有效作者令牌可见草稿，被撤权（版本变化/黑名单）后降级为访客返回 404
        String freshAuthorToken = jwtTokenProvider.generateToken(normalUser);
        mockMvc.perform(get("/api/articles/42")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + freshAuthorToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(42));

        when(userService.findForSession(7)).thenReturn(activeUser(7, "writer", "普通作者", 0, 9L));
        mockMvc.perform(get("/api/articles/42")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + freshAuthorToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
    }

    @Test
    void globalExceptionHandlerShouldHandleValidationBusiness1015And1016Errors() throws Exception {
        // 1. @Valid JSON 校验失败 -> 400 VALIDATION_ERROR + fieldErrors
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"\",\"email\":\"not-an-email\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.fieldErrors.username").exists())
                .andExpect(jsonPath("$.error.fieldErrors.email").exists());

        // 2. JSON 语法错误 -> 400 INVALID_JSON
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{broken-json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_JSON"));

        // 3. @Validated 方法参数约束失败 -> 400 VALIDATION_ERROR
        mockMvc.perform(get("/api/probe/constrained").param("page", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.fieldErrors.page").exists());

        // 4. 10.15 超大整数导致 int 转换失败 -> 400 VALIDATION_ERROR
        mockMvc.perform(get("/api/probe/pagination").param("page", "9999999999999"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.fieldErrors.page").exists());

        // 5. 10.15 PaginationValidator 超界 -> 400 VALIDATION_ERROR
        mockMvc.perform(get("/api/probe/pagination").param("page", "100001").param("pageSize", "10"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.message").value(containsString("100000")));

        // 6. 10.16 批量删除非法 ID -> 400 VALIDATION_ERROR
        mockMvc.perform(get("/api/probe/batch-invalid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.message").value(containsString("正整数")));

        // 7. 缺少必填查询参数 -> 400 VALIDATION_ERROR
        mockMvc.perform(get("/api/probe/required-param"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.fieldErrors.keyword").exists());

        // 8. BusinessException（含 10.14 草稿评论拒绝）
        mockMvc.perform(get("/api/probe/business-forbidden"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));

        mockMvc.perform(get("/api/probe/draft-comment-forbidden"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("DRAFT_COMMENT_FORBIDDEN"));

        // 9. 文件大小超限 -> 413 FILE_TOO_LARGE & HTTP 方法不支持 -> 405 METHOD_NOT_ALLOWED
        mockMvc.perform(get("/api/probe/file-too-large"))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.error.code").value("FILE_TOO_LARGE"));

        mockMvc.perform(delete("/api/auth/check-username"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.error.code").value("METHOD_NOT_ALLOWED"));

        mockMvc.perform(get("/api/probe/no-handler"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
    }

    @Test
    void globalExceptionHandlerShouldHandleD01DatabaseFailuresAndHideInternalDetails() throws Exception {
        // 数据库连接不可用 -> 503 SERVICE_UNAVAILABLE
        mockMvc.perform(get("/api/probe/db-down"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error.code").value("SERVICE_UNAVAILABLE"))
                .andExpect(jsonPath("$.error.message").value(not(containsString("jdbc"))));

        mockMvc.perform(get("/api/probe/db-conn"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error.code").value("SERVICE_UNAVAILABLE"));

        // MyBatis 包装瞬时连接故障 -> 503 SERVICE_UNAVAILABLE
        mockMvc.perform(get("/api/probe/mybatis-transient"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error.code").value("SERVICE_UNAVAILABLE"));

        // 唯一键冲突 -> 409 CONFLICT
        mockMvc.perform(get("/api/probe/db-duplicate"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CONFLICT"));

        // SQL 语法/一般持久层错误 -> 500 DATABASE_ERROR（不得泄露 SQL 文本）
        mockMvc.perform(get("/api/probe/db-grammar"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error.code").value("DATABASE_ERROR"))
                .andExpect(jsonPath("$.error.message").value(not(containsString("SELECT * FROM secret_table"))));

        mockMvc.perform(get("/api/probe/mybatis-error"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error.code").value("DATABASE_ERROR"));

        // 未捕获兜底异常 -> 500 INTERNAL_ERROR（不得泄露内部堆栈信息）
        mockMvc.perform(get("/api/probe/unexpected"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.error.message").value(not(containsString("secret-stack-detail"))));
    }

    @Test
    void legacySessionCsrfAndEncodingFilterFilesShouldBeRemoved() {
        assertFalse(Files.exists(Paths.get("src", "main", "java", "com", "blog", "api", "security",
                "ApiSecurityFilter.java")));
        assertFalse(Files.exists(Paths.get("src", "main", "java", "com", "blog", "api", "security",
                "AuthenticatedSessionManager.java")));
        assertFalse(Files.exists(Paths.get("src", "main", "java", "com", "blog", "api", "security",
                "CsrfTokenManager.java")));
        assertFalse(Files.exists(Paths.get("src", "main", "java", "com", "blog", "api", "security",
                "SessionIdentity.java")));
        assertFalse(Files.exists(Paths.get("src", "main", "java", "com", "blog", "filter",
                "EncodingFilter.java")));
        assertFalse(Files.exists(Paths.get("src", "main", "java", "com", "blog", "api", "exception",
                "ApiException.java")));
    }

    private static User activeUser(int id, String username, String nickname, int role, Long authVersion) {
        User user = new User();
        user.setId(id);
        user.setUsername(username);
        user.setNickname(nickname);
        user.setRole(role);
        user.setStatus(1);
        user.setAuthVersion(authVersion);
        return user;
    }

    @TestConfiguration
    @EnableWebMvc
    @Import({
            WebMvcConfig.class,
            OpenApiConfig.class,
            GlobalExceptionHandler.class,
            AuthInterceptor.class,
            JwtTokenProvider.class
    })
    static class TestWebConfig {

        @Bean
        Clock clock() {
            return Clock.fixed(Instant.parse("2026-12-21T10:00:00Z"), ZoneOffset.UTC);
        }

        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper();
        }

        @Bean
        UserService userService() {
            return mock(UserService.class);
        }

        @Bean
        TokenBlacklistService tokenBlacklistService(Clock clock) {
            return new TokenBlacklistServiceImpl(null, clock, 30);
        }

        @Bean
        MethodValidationPostProcessor methodValidationPostProcessor() {
            return new MethodValidationPostProcessor();
        }

        @Bean
        ProbeController probeController() {
            return new ProbeController();
        }
    }

    @RestController
    @Validated
    static class ProbeController {

        @GetMapping("/api/auth/check-username")
        public ApiResponse<Map<String, Boolean>> checkUsername(@RequestParam String username) {
            return ApiResponse.success(Map.of("available", true));
        }

        @PostMapping("/api/auth/register")
        public ApiResponse<String> register(@Valid @RequestBody RegisterProbeRequest request) {
            return ApiResponse.success(request.getUsername());
        }

        @GetMapping("/api/me/probe")
        public ApiResponse<Map<String, Object>> meProbe(HttpServletRequest request) {
            User user = CurrentPrincipal.require(request);
            return ApiResponse.success(Map.of("id", user.getId(), "nickname", user.getNickname()));
        }

        @GetMapping("/api/admin/probe")
        public ApiResponse<Map<String, Object>> adminProbe(HttpServletRequest request) {
            User admin = CurrentPrincipal.require(request);
            return ApiResponse.success(Map.of("id", admin.getId(), "role", admin.getRole()));
        }

        @GetMapping("/api/articles/{id}")
        public ApiResponse<Map<String, Object>> draftArticleProbe(
                @PathVariable int id,
                HttpServletRequest request
        ) {
            User viewer = CurrentPrincipal.optional(request);
            // 模拟 ID=42 是 userId=7 的草稿文章：仅作者本人或管理员可见，访客返回 404
            if (id == 42 && (viewer == null || (!viewer.isAdmin() && !Integer.valueOf(7).equals(viewer.getId())))) {
                throw BusinessException.notFound("文章不存在");
            }
            return ApiResponse.success(Map.of("id", id, "draft", true));
        }

        @GetMapping("/api/probe/no-handler")
        public ApiResponse<Void> noHandler() throws NoHandlerFoundException {
            throw new NoHandlerFoundException("GET", "/api/unknown", new HttpHeaders());
        }

        @GetMapping("/api/probe/constrained")
        public ApiResponse<Integer> constrained(@RequestParam @Min(value = 1, message = "页码最小为 1") int page) {
            return ApiResponse.success(page);
        }

        @GetMapping("/api/probe/pagination")
        public ApiResponse<Integer> pagination(
                @RequestParam(defaultValue = "1") int page,
                @RequestParam(defaultValue = "10") int pageSize
        ) {
            PaginationValidator.validate(page, pageSize);
            return ApiResponse.success(page);
        }

        @GetMapping("/api/probe/batch-invalid")
        public ApiResponse<Void> batchInvalid() {
            throw new IllegalArgumentException("批量删除文章 ID 必须全部为正整数");
        }

        @GetMapping("/api/probe/required-param")
        public ApiResponse<String> requiredParam(@RequestParam String keyword) {
            return ApiResponse.success(keyword);
        }

        @GetMapping("/api/probe/business-forbidden")
        public ApiResponse<Void> businessForbidden() {
            throw BusinessException.forbidden("只能操作自己的文章");
        }

        @GetMapping("/api/probe/draft-comment-forbidden")
        public ApiResponse<Void> draftCommentForbidden() {
            throw new BusinessException(ErrorCode.DRAFT_COMMENT_FORBIDDEN);
        }

        @GetMapping("/api/probe/file-too-large")
        public ApiResponse<Void> fileTooLarge() {
            throw new MaxUploadSizeExceededException(10L * 1024 * 1024);
        }

        @GetMapping("/api/probe/db-down")
        public ApiResponse<Void> dbDown() {
            throw new DataAccessResourceFailureException("jdbc:mysql://secret-host down");
        }

        @GetMapping("/api/probe/db-conn")
        public ApiResponse<Void> dbConn() {
            throw new CannotGetJdbcConnectionException("Failed to obtain JDBC Connection");
        }

        @GetMapping("/api/probe/mybatis-transient")
        public ApiResponse<Void> mybatisTransient() {
            throw new PersistenceException("transient failure",
                    new SQLTransientConnectionException("pool exhausted"));
        }

        @GetMapping("/api/probe/db-duplicate")
        public ApiResponse<Void> dbDuplicate() {
            throw new DuplicateKeyException("Duplicate entry 'alice' for key 'uk_username'");
        }

        @GetMapping("/api/probe/db-grammar")
        public ApiResponse<Void> dbGrammar() {
            throw new BadSqlGrammarException("query", "SELECT * FROM secret_table", new SQLException("syntax error"));
        }

        @GetMapping("/api/probe/mybatis-error")
        public ApiResponse<Void> mybatisError() {
            throw new PersistenceException("mapper execution error");
        }

        @GetMapping("/api/probe/unexpected")
        public ApiResponse<Void> unexpected() {
            throw new RuntimeException("secret-stack-detail");
        }
    }

    static class RegisterProbeRequest {

        @NotBlank(message = "请输入用户名")
        private String username;

        @Email(message = "请输入有效邮箱")
        private String email;

        public String getUsername() {
            return username;
        }

        public void setUsername(String username) {
            this.username = username;
        }

        public String getEmail() {
            return email;
        }

        public void setEmail(String email) {
            this.email = email;
        }
    }
}
