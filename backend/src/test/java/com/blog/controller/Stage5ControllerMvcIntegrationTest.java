package com.blog.controller;

import com.blog.api.security.CurrentPrincipal;
import com.blog.api.upload.UploadStorage;
import com.blog.config.OpenApiConfig;
import com.blog.config.WebMvcConfig;
import com.blog.entity.Article;
import com.blog.entity.Category;
import com.blog.entity.Comment;
import com.blog.entity.User;
import com.blog.exception.GlobalExceptionHandler;
import com.blog.filter.RequestLoggingFilter;
import com.blog.interceptor.AuthInterceptor;
import com.blog.mapper.ArticleMapper;
import com.blog.mapper.CommentMapper;
import com.blog.media.model.MediaType;
import com.blog.media.service.AttachmentDownloadNameService;
import com.blog.media.service.MediaUploadService;
import com.blog.security.JwtTokenProvider;
import com.blog.service.ArticleExportService;
import com.blog.service.ArticleService;
import com.blog.service.CategoryService;
import com.blog.service.CommentService;
import com.blog.service.OnlineUserService;
import com.blog.service.TokenBlacklistService;
import com.blog.service.UserService;
import com.blog.service.impl.ArticleExportServiceImpl;
import com.blog.service.impl.CommentServiceImpl;
import com.blog.service.impl.OnlineUserServiceImpl;
import com.blog.service.impl.TokenBlacklistServiceImpl;
import com.blog.util.PaginationValidator;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.pagehelper.PageInfo;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.MethodValidationPostProcessor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import javax.servlet.ServletOutputStream;
import javax.servlet.WriteListener;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Method;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.SQLException;
import java.text.SimpleDateFormat;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.TimeZone;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 阶段 5 全量 8 个 {@code @RestController} Spring MVC / MockMvc 集成与回归测试。
 * <p>
 * 完整验证认证、首页、分类、文章、评论、用户中心、媒体上传下载与后台管理全链路，
 * 以及历史遗留问题 10.8、10.14、10.15、10.16、10.19、10.20、D-01 和遗留 Servlet/Gson/Part 彻底清理。
 */
@SpringJUnitWebConfig(classes = Stage5ControllerMvcIntegrationTest.TestMvcConfig.class)
@TestPropertySource(properties = {
        "blog.jwt.secret=stage5-full-controller-mvc-test-jwt-secret-key-2026-32bytes",
        "blog.jwt.expire-seconds=3600",
        "blog.cors.allowed-origins=http://localhost:5173,http://127.0.0.1:5173",
        "blog.upload.dir="
})
class Stage5ControllerMvcIntegrationTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private FilterRegistrationBean<RequestLoggingFilter> requestLoggingFilterRegistration;

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    @Autowired
    private UserService userService;

    @Autowired
    private ArticleService articleService;

    @Autowired
    private CategoryService categoryService;

    @Autowired
    private MediaUploadService mediaUploadService;

    @Autowired
    private AttachmentDownloadNameService downloadNameService;

    @Autowired
    private ArticleMapper commentArticleMapper;

    @Autowired
    private CommentMapper commentMapper;

    @Autowired
    private AdminController adminController;

    private MockMvc mockMvc;
    private User normalUser;
    private User adminUser;
    private String userToken;
    private String adminToken;

    @BeforeEach
    void setUp() {
        reset(userService, articleService, categoryService, mediaUploadService,
                downloadNameService, commentArticleMapper, commentMapper);

        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .addFilters(requestLoggingFilterRegistration.getFilter())
                .build();

        normalUser = activeUser(7, "writer", "普通作者", 0, 1L);
        adminUser = activeUser(1, "admin", "系统管理员", 1, 1L);
        userToken = jwtTokenProvider.generateToken(normalUser);
        adminToken = jwtTokenProvider.generateToken(adminUser);

        when(userService.findForSession(7)).thenReturn(normalUser);
        when(userService.findForSession(1)).thenReturn(adminUser);
    }

    @Test
    void allEightRestControllersShouldBeWiredAndAllLegacyArtifactsRemoved() throws Exception {
        List<Class<?>> controllers = Arrays.asList(
                AuthController.class,
                HomeController.class,
                CategoryController.class,
                ArticleController.class,
                CommentController.class,
                MeController.class,
                MediaController.class,
                AdminController.class
        );
        boolean hasGet = false;
        boolean hasPost = false;
        boolean hasPut = false;
        boolean hasDelete = false;
        for (Class<?> controllerClass : controllers) {
            assertNotNull(controllerClass.getAnnotation(RestController.class),
                    controllerClass.getSimpleName() + " 必须标注 @RestController");
            assertNotNull(webApplicationContext.getBean(controllerClass));
            for (Method method : controllerClass.getDeclaredMethods()) {
                if (method.isAnnotationPresent(GetMapping.class)) hasGet = true;
                if (method.isAnnotationPresent(PostMapping.class)) hasPost = true;
                if (method.isAnnotationPresent(PutMapping.class)) hasPut = true;
                if (method.isAnnotationPresent(DeleteMapping.class)) hasDelete = true;
            }
        }
        assertTrue(hasGet && hasPost && hasPut && hasDelete, "8 个控制器必须完整覆盖 GET/POST/PUT/DELETE");

        // 彻底清理遗留包与文件校验
        assertFalse(Files.exists(Paths.get("src", "main", "java", "com", "blog", "api", "servlet")));
        assertFalse(Files.exists(Paths.get("src", "main", "java", "com", "blog", "api", "exception", "ApiException.java")));
        assertFalse(Files.exists(Paths.get("src", "main", "java", "com", "blog", "api", "dto")));
        assertFalse(Files.exists(Paths.get("src", "main", "java", "com", "blog", "api", "support", "DtoMapper.java")));

        String pom = Files.readString(Paths.get("pom.xml"), StandardCharsets.UTF_8);
        assertFalse(pom.contains("com.google.code.gson"), "阶段 5 必须从 pom.xml 移除 gson 依赖");

        try (Stream<Path> javaFiles = Files.walk(Paths.get("src", "main", "java"))) {
            List<Path> partUsages = javaFiles
                    .filter(p -> p.toString().endsWith(".java"))
                    .filter(p -> {
                        try {
                            String content = Files.readString(p, StandardCharsets.UTF_8);
                            return content.contains("javax.servlet.http.Part")
                                    || content.contains("com.google.gson");
                        } catch (Exception e) {
                            throw new RuntimeException(e);
                        }
                    })
                    .collect(Collectors.toList());
            assertTrue(partUsages.isEmpty(), "主代码不得残留 javax.servlet.http.Part 或 Gson 引用：" + partUsages);
        }
    }

    @Test
    void authControllerShouldHandleSessionRegisterLoginValidationAndLogoutBlacklist() throws Exception {
        // 1. 匿名会话必须显式保留 "user":null
        mockMvc.perform(get("/api/auth/session"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.authenticated").value(false))
                .andExpect(jsonPath("$.data.user").value(nullValue()))
                .andExpect(content().string(containsString("\"user\":null")));

        // 2. 已登录会话返回脱敏 UserVo（绝不含 password / authVersion）
        mockMvc.perform(get("/api/auth/session")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.authenticated").value(true))
                .andExpect(jsonPath("$.data.user.username").value("writer"))
                .andExpect(content().string(not(containsString("password"))))
                .andExpect(content().string(not(containsString("authVersion"))));

        // 3. 用户名可用性检查
        when(userService.usernameExists("new_user")).thenReturn(false);
        when(userService.usernameExists("writer")).thenReturn(true);
        mockMvc.perform(get("/api/auth/check-username").param("username", "new_user"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.available").value(true));
        mockMvc.perform(get("/api/auth/check-username").param("username", "writer"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.available").value(false));
        mockMvc.perform(get("/api/auth/check-username").param("username", "   "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.available").value(false));

        // 4. 注册参数 @Valid 校验
        mockMvc.perform(post("/api/auth/register")
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"a\",\"password\":\"123\",\"nickname\":\"\",\"email\":\"bad\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.fieldErrors.username").exists())
                .andExpect(jsonPath("$.error.fieldErrors.password").exists())
                .andExpect(jsonPath("$.error.fieldErrors.nickname").exists())
                .andExpect(jsonPath("$.error.fieldErrors.email").exists());

        // 5. 注册成功返回 201
        when(userService.register("new_user", "secret123", "新作者", "new@example.com")).thenReturn(null);
        mockMvc.perform(post("/api/auth/register")
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"new_user\",\"password\":\"secret123\",\"nickname\":\"新作者\",\"email\":\"new@example.com\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.username").value("new_user"))
                .andExpect(jsonPath("$.message").value("注册成功，请登录"));

        // 6. 登录失败返回 401 INVALID_CREDENTIALS，成功返回真实 JWT
        when(userService.login("writer", "wrong")).thenReturn(null);
        mockMvc.perform(post("/api/auth/login")
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"writer\",\"password\":\"wrong\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_CREDENTIALS"));

        when(userService.login("writer", "secret123")).thenReturn(normalUser);
        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"writer\",\"password\":\"secret123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.token").isNotEmpty())
                .andExpect(jsonPath("$.data.expiresIn").value(3600))
                .andExpect(jsonPath("$.data.user.id").value(7))
                .andReturn();

        String issuedToken = new ObjectMapper()
                .readTree(loginResult.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data").path("token").asText();

        // 7. 注销后同一令牌立即进入黑名单并被后续受保护请求拒绝（401）
        mockMvc.perform(post("/api/auth/logout")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + issuedToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.authenticated").value(false));

        mockMvc.perform(get("/api/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + issuedToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"));
    }

    @Test
    void homeAndCategoryControllersShouldUsePublicPublishedArticleCounts1019() throws Exception {
        Article featured = sampleArticle(10, "精选文章", 7, 1, 1);
        Category publicCategory = sampleCategory(1, "JavaEE", 2);
        when(articleService.findPublished(1, 6)).thenReturn(List.of(featured));
        when(categoryService.findAllWithPublishedArticleCount()).thenReturn(List.of(publicCategory));
        when(articleService.getPublishedTotalCount()).thenReturn(12);
        when(categoryService.getTotalCount()).thenReturn(4);
        when(userService.getTotalCount()).thenReturn(5);

        mockMvc.perform(get("/api/home"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.featuredArticles", hasSize(1)))
                .andExpect(jsonPath("$.data.categories[0].articleCount").value(2))
                .andExpect(jsonPath("$.data.stats.articles").value(12))
                .andExpect(jsonPath("$.data.stats.categories").value(4))
                .andExpect(jsonPath("$.data.stats.authors").value(5));

        mockMvc.perform(get("/api/categories"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].name").value("JavaEE"))
                .andExpect(jsonPath("$.data[0].articleCount").value(2));

        mockMvc.perform(get("/api/categories/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(1))
                .andExpect(jsonPath("$.data.articleCount").value(2));

        mockMvc.perform(get("/api/categories/999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));

        mockMvc.perform(get("/api/categories/0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));

        verify(categoryService, never()).findAllWithAllArticleCount();
    }

    @Test
    void articleControllerShouldSupportCombinedFilterSorting1015PaginationDraftVisibilityAndCrud() throws Exception {
        Article published = sampleArticle(20, "SpringBoot 实战", 7, 3, 1);
        PageInfo<Article> pageInfo = new PageInfo<>(List.of(published));
        pageInfo.setTotal(17L);

        when(articleService.findPublishedPage(3, "Spring", "viewCount", "asc", 2, 8))
                .thenReturn(pageInfo);
        when(categoryService.findAllWithPublishedArticleCount())
                .thenReturn(List.of(sampleCategory(3, "后端开发", 5)));

        // 1. 10.20 组合筛选（q + category）+ 白名单列排序 + 分页
        mockMvc.perform(get("/api/articles")
                        .param("page", "2")
                        .param("pageSize", "8")
                        .param("q", "Spring")
                        .param("category", "3")
                        .param("sortBy", "viewCount")
                        .param("sortOrder", "asc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.articles.items", hasSize(1)))
                .andExpect(jsonPath("$.data.articles.page").value(2))
                .andExpect(jsonPath("$.data.articles.pageSize").value(8))
                .andExpect(jsonPath("$.data.articles.total").value(17))
                .andExpect(jsonPath("$.data.articles.totalPages").value(3))
                .andExpect(jsonPath("$.data.categories[0].articleCount").value(5));

        // 2. 兼容 pageNum / keyword / categoryId 参数别名
        when(articleService.findPublishedPage(3, "Spring", null, null, 1, 10))
                .thenReturn(pageInfo);
        mockMvc.perform(get("/api/articles")
                        .param("pageNum", "1")
                        .param("pageSize", "10")
                        .param("keyword", "Spring")
                        .param("categoryId", "3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.articles.items[0].id").value(20));

        // 3. 10.15 分页边界保护（超界、0、超大整数溢出均返回 400 VALIDATION_ERROR）
        doAnswer(invocation -> {
            PaginationValidator.validate(invocation.getArgument(4), invocation.getArgument(5));
            return pageInfo;
        }).when(articleService).findPublishedPage(any(), any(), any(), any(), anyInt(), anyInt());

        mockMvc.perform(get("/api/articles").param("page", "100001"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
        mockMvc.perform(get("/api/articles").param("pageSize", "101"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
        mockMvc.perform(get("/api/articles").param("page", "9999999999999"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));

        // 4. 详情可见性与阅读量递增：已发布递增浏览量；草稿对访客 404，对作者 200 且不递增浏览量
        when(articleService.findVisibleById(20, null, false)).thenReturn(published);
        when(commentMapper.selectByArticleId(20)).thenReturn(Collections.emptyList());
        mockMvc.perform(get("/api/articles/20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.article.title").value("SpringBoot 实战"));
        verify(articleService).incrementViewCount(20);

        Article draft = sampleArticle(21, "我的草稿", 7, 3, 0);
        when(articleService.findVisibleById(21, null, false)).thenReturn(null);
        when(articleService.findVisibleById(21, 7, false)).thenReturn(draft);
        mockMvc.perform(get("/api/articles/21"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        mockMvc.perform(get("/api/articles/21")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.article.status").value(0));
        verify(articleService, never()).incrementViewCount(21);

        // 5. 创建/更新/删除鉴权与作者权限校验
        mockMvc.perform(post("/api/articles")
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"匿名发文\",\"content\":\"<p>ok</p>\",\"categoryId\":1}"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/articles")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"\",\"content\":\"\",\"categoryId\":null}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.fieldErrors.title").exists())
                .andExpect(jsonPath("$.error.fieldErrors.content").exists())
                .andExpect(jsonPath("$.error.fieldErrors.categoryId").exists());

        when(articleService.publish(any(Article.class))).thenAnswer(invocation -> {
            ((Article) invocation.getArgument(0)).setId(30);
            return null;
        });
        mockMvc.perform(post("/api/articles")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"新文章\",\"content\":\"<p>正文</p>\",\"categoryId\":1,\"status\":1}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.id").value(30));

        // 尝试修改他人文章 -> 403 FORBIDDEN
        Article otherArticle = sampleArticle(40, "他人文章", 99, 1, 1);
        when(articleService.findById(40)).thenReturn(otherArticle);
        mockMvc.perform(put("/api/articles/40")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"越权改写\",\"content\":\"<p>x</p>\",\"categoryId\":1}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));

        // 管理员可更新并删除任意文章
        when(articleService.update(any(Article.class))).thenReturn(null);
        when(articleService.delete(40)).thenReturn(true);
        mockMvc.perform(put("/api/articles/40")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"管理员修订\",\"content\":\"<p>ok</p>\",\"categoryId\":1,\"status\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value("管理员修订"));

        mockMvc.perform(delete("/api/articles/40")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(40));
    }

    @Test
    void commentControllerShouldEnforce1014DraftCommentPermissionMatrixEndToEnd() throws Exception {
        Article draftBy99 = sampleArticle(50, "私密草稿", 99, 1, 0);
        Article draftBy7 = sampleArticle(51, "作者草稿", 7, 1, 0);
        Article published = sampleArticle(52, "公开文章", 99, 1, 1);

        when(commentArticleMapper.selectById(999)).thenReturn(null);
        when(commentArticleMapper.selectById(50)).thenReturn(draftBy99);
        when(commentArticleMapper.selectById(51)).thenReturn(draftBy7);
        when(commentArticleMapper.selectById(52)).thenReturn(published);
        when(commentMapper.insert(any(Comment.class))).thenReturn(1);

        // 1. 不存在文章 -> 404
        MvcResult missingRes = mockMvc.perform(post("/api/articles/999/comments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"试探\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"))
                .andReturn();

        // 2. 普通用户评论他人不可见草稿 -> 与不存在完全一致的 404（防存在性探测）
        MvcResult otherDraftRes = mockMvc.perform(post("/api/articles/50/comments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"探测他人草稿\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"))
                .andReturn();
        assertEquals(
                missingRes.getResponse().getContentAsString(StandardCharsets.UTF_8),
                otherDraftRes.getResponse().getContentAsString(StandardCharsets.UTF_8)
        );

        // 3. 作者本人评论自己草稿 -> 400 DRAFT_COMMENT_FORBIDDEN
        mockMvc.perform(post("/api/articles/51/comments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"作者评草稿\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("DRAFT_COMMENT_FORBIDDEN"));

        // 4. 管理员评论他人草稿 -> 400 DRAFT_COMMENT_FORBIDDEN
        mockMvc.perform(post("/api/articles/50/comments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"管理员评草稿\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("DRAFT_COMMENT_FORBIDDEN"));

        verify(commentMapper, never()).insert(any());

        // 5. 评论已发布文章 -> 201 Created 且保留原文纯文本入库
        mockMvc.perform(post("/api/articles/52/comments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"Spring & Vue 写得很好\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.articleId").value(52));

        ArgumentCaptor<Comment> captor = ArgumentCaptor.forClass(Comment.class);
        verify(commentMapper).insert(captor.capture());
        assertEquals("Spring & Vue 写得很好", captor.getValue().getContent());

        // 6. 删除评论权限：非本人 -> 403，作者本人 -> 200
        Comment commentBy99 = new Comment("hello", 99, 52);
        commentBy99.setId(88);
        when(commentMapper.selectById(88)).thenReturn(commentBy99);
        when(commentMapper.deleteById(88)).thenReturn(1);

        mockMvc.perform(delete("/api/comments/88")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));

        mockMvc.perform(delete("/api/comments/88")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(88));

        // 7. 查询评论列表同样执行草稿可见性防探测
        when(articleService.findVisibleById(50, 7, false)).thenReturn(null);
        when(articleService.findVisibleById(52, null, false)).thenReturn(published);
        when(commentMapper.selectByArticleId(52)).thenReturn(List.of(commentBy99));
        mockMvc.perform(get("/api/articles/50/comments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        mockMvc.perform(get("/api/articles/52/comments"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].id").value(88));
    }

    @Test
    void meControllerShouldHandleProfilePasswordMyArticlesAndAvatarMultipartUpload() throws Exception {
        User current = activeUser(7, "writer", "旧昵称", 0, 1L);
        current.setEmail("old@example.com");
        current.setBio("旧寄语");
        when(userService.findById(7)).thenReturn(current);
        when(userService.updateProfile(any(User.class))).thenReturn(true);

        mockMvc.perform(get("/api/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nickname").value("旧昵称"));

        // 更新资料并将纯空白 bio 归零为 null
        mockMvc.perform(put("/api/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"nickname\":\"新昵称\",\"email\":\"new@example.com\",\"bio\":\"   \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nickname").value("新昵称"))
                .andExpect(jsonPath("$.data.bio").value(nullValue()));

        // 修改密码
        when(userService.changePassword(7, "old123", "new12345")).thenReturn(null);
        mockMvc.perform(put("/api/me/password")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"oldPassword\":\"old123\",\"newPassword\":\"new12345\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.changed").value(true));

        // 我的文章分页
        PageInfo<Article> myPage = new PageInfo<>(List.of(sampleArticle(60, "个人草稿", 7, 1, 0)));
        myPage.setTotal(1L);
        when(articleService.findPageByCondition(0, null, 7, null, "updateTime", "desc", 1, 10))
                .thenReturn(myPage);
        mockMvc.perform(get("/api/me/articles")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .param("status", "0")
                        .param("sortBy", "updateTime")
                        .param("sortOrder", "desc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value(60));

        // 头像 MultipartFile 上传 -> 201
        MockMultipartFile avatar = new MockMultipartFile(
                "file", "avatar.png", "image/png", new byte[]{1, 2, 3, 4}
        );
        UploadStorage.UploadResult avatarResult = new UploadStorage.UploadResult(
                "avatar_u7.png", "avatar.png", "/uploads/avatars/u7.png", "image/png", 4L
        );
        when(mediaUploadService.replaceAvatar(any(MultipartFile.class), eq(7), eq("")))
                .thenReturn(avatarResult);

        mockMvc.perform(multipart("/api/me/avatar")
                        .file(avatar)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.storedName").value("avatar_u7.png"))
                .andExpect(jsonPath("$.data.url").value("/uploads/avatars/u7.png"));

        // 头像非法格式 -> 400 VALIDATION_ERROR + fieldErrors.file
        when(mediaUploadService.replaceAvatar(any(MultipartFile.class), eq(7), eq("")))
                .thenThrow(new IllegalArgumentException("仅支持 JPG、PNG、GIF 或 WebP 图片"));
        MockMultipartFile badAvatar = new MockMultipartFile("file", "bad.txt", "text/plain", new byte[]{1});
        mockMvc.perform(multipart("/api/me/avatar")
                        .file(badAvatar)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.fieldErrors.file").exists());
    }

    @Test
    void mediaControllerShouldSupportSingleBatchUploadsAuthenticatedDownloadAndPublicMedia(
            @TempDir Path tempStorageRoot
    ) throws Exception {
        // 1. 单文件图片上传 & 附件上传
        MockMultipartFile image = new MockMultipartFile("file", "pic.png", "image/png", new byte[]{1, 2});
        when(mediaUploadService.upload(any(MultipartFile.class), eq(MediaType.ARTICLE_IMAGE), eq(7), eq("")))
                .thenReturn(new UploadStorage.UploadResult(
                        "image_pic-1.png", "pic.png", "/uploads/images/pic-1.png", "image/png", 2L
                ));
        mockMvc.perform(multipart("/api/uploads/images")
                        .file(image)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.storedName").value("image_pic-1.png"))
                .andExpect(jsonPath("$.data.url").value("/uploads/images/pic-1.png"));

        MockMultipartFile attachment = new MockMultipartFile("file", "doc.pdf", "application/pdf", new byte[]{3, 4});
        when(mediaUploadService.upload(any(MultipartFile.class), eq(MediaType.ATTACHMENT), eq(7), eq("")))
                .thenReturn(new UploadStorage.UploadResult(
                        "file_doc-1.pdf", "doc.pdf", "/api/files/doc-1.pdf/download", "application/pdf", 2L
                ));
        mockMvc.perform(multipart("/api/uploads/files")
                        .file(attachment)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.url").value("/api/files/doc-1.pdf/download"));

        // 2. 多文件批量上传（图片与附件）
        MockMultipartFile batchFile1 = new MockMultipartFile("files", "1.pdf", "application/pdf", new byte[]{1});
        MockMultipartFile batchFile2 = new MockMultipartFile("files", "2.pdf", "application/pdf", new byte[]{2});
        when(mediaUploadService.uploadBatch(any(MultipartFile[].class), eq(MediaType.ATTACHMENT), eq(7), eq("")))
                .thenReturn(List.of(
                        new UploadStorage.UploadResult("file_b1.pdf", "1.pdf", "/api/files/b1.pdf/download", "application/pdf", 1L),
                        new UploadStorage.UploadResult("file_b2.pdf", "2.pdf", "/api/files/b2.pdf/download", "application/pdf", 1L)
                ));
        mockMvc.perform(multipart("/api/uploads/files/batch")
                        .file(batchFile1)
                        .file(batchFile2)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data", hasSize(2)))
                .andExpect(jsonPath("$.data[0].originalName").value("1.pdf"))
                .andExpect(jsonPath("$.data[1].originalName").value("2.pdf"));

        MockMultipartFile batchImg1 = new MockMultipartFile("files", "a.png", "image/png", new byte[]{1});
        MockMultipartFile batchImg2 = new MockMultipartFile("files", "b.jpg", "image/jpeg", new byte[]{2});
        when(mediaUploadService.uploadBatch(any(MultipartFile[].class), eq(MediaType.ARTICLE_IMAGE), eq(7), eq("")))
                .thenReturn(List.of(
                        new UploadStorage.UploadResult("image_a.png", "a.png", "/uploads/images/a.png", "image/png", 1L),
                        new UploadStorage.UploadResult("image_b.jpg", "b.jpg", "/uploads/images/b.jpg", "image/jpeg", 1L)
                ));
        mockMvc.perform(multipart("/api/uploads/images/batch")
                        .file(batchImg1)
                        .file(batchImg2)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data", hasSize(2)))
                .andExpect(jsonPath("$.data[0].url").value("/uploads/images/a.png"));

        when(mediaUploadService.uploadBatch(any(MultipartFile[].class), eq(MediaType.ARTICLE_IMAGE), eq(7), eq("")))
                .thenThrow(new IllegalArgumentException("单次最多批量上传 10 个文件"));
        mockMvc.perform(multipart("/api/uploads/images/batch")
                        .file(batchImg1)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.fieldErrors.files").exists());

        // 3. 登录下载附件：准备真实临时文件，覆盖未登录 401、非法名 400、缺失 404、中文原名与兼容前缀、数据库故障 503
        String urlFileName = "12345678-1234-1234-1234-123456789abc.pdf";
        byte[] pdfBytes = new byte[]{9, 8, 7, 6};
        Path storedFile = tempStorageRoot.resolve("file").resolve("file_" + urlFileName);
        Files.createDirectories(storedFile.getParent());
        Files.write(storedFile, pdfBytes);

        Path publicImage = tempStorageRoot.resolve("image").resolve("image_demo-pic.png");
        Files.createDirectories(publicImage.getParent());
        byte[] pngBytes = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47};
        Files.write(publicImage, pngBytes);

        withStorageProperty(tempStorageRoot, () -> {
            // 未登录下载 -> 401，不查库
            mockMvc.perform(get("/api/files/" + urlFileName + "/download"))
                    .andExpect(status().isUnauthorized());
            verifyNoInteractions(downloadNameService);

            // 非法文件名 -> 400 INVALID_FILE_NAME，不查库
            mockMvc.perform(get("/api/files/\"quoted.pdf\"/download")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_FILE_NAME"));
            verifyNoInteractions(downloadNameService);

            // 文件不存在 -> 404，不查库
            mockMvc.perform(get("/api/files/missing.pdf/download")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
            verifyNoInteractions(downloadNameService);

            // 规范 URL 与历史 file_ 前缀 URL 均解析为同一规范名，忽略伪造 query 参数，保留中文原名
            when(downloadNameService.resolveDownloadName(urlFileName)).thenReturn("课程笔记 第1章.pdf");
            MvcResult canonicalDownload = mockMvc.perform(get("/api/files/" + urlFileName + "/download")
                            .param("filename", "伪造.exe")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                    .andExpect(status().isOk())
                    .andReturn();
            String disposition = canonicalDownload.getResponse().getHeader("Content-Disposition");
            assertNotNull(disposition);
            assertEquals("课程笔记 第1章.pdf", decodeFilenameStar(disposition));
            assertFalse(disposition.contains("伪造.exe"));
            assertArrayEquals(pdfBytes, canonicalDownload.getResponse().getContentAsByteArray());

            mockMvc.perform(get("/api/files/file_" + urlFileName + "/download")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                    .andExpect(status().isOk());
            verify(downloadNameService, times(2)).resolveDownloadName(urlFileName);

            // 原名查询阶段数据库故障 -> 503 SERVICE_UNAVAILABLE 且未写入 Content-Disposition
            when(downloadNameService.resolveDownloadName(urlFileName))
                    .thenThrow(new DataAccessResourceFailureException("media table down", new SQLException("down")));
            mockMvc.perform(get("/api/files/" + urlFileName + "/download")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(header().doesNotExist("Content-Disposition"))
                    .andExpect(jsonPath("$.error.code").value("SERVICE_UNAVAILABLE"));

            // 4. 公开媒体读取：放行合法图片并设置 nosniff + immutable；拒绝带物理前缀或不存在文件
            MvcResult publicImgRes = mockMvc.perform(get("/uploads/images/demo-pic.png"))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Content-Type", "image/png"))
                    .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                    .andExpect(header().string("Cache-Control", containsString("immutable")))
                    .andReturn();
            assertArrayEquals(pngBytes, publicImgRes.getResponse().getContentAsByteArray());

            mockMvc.perform(get("/uploads/images/image_demo-pic.png"))
                    .andExpect(status().isNotFound());
            mockMvc.perform(get("/uploads/files/demo-pic.png"))
                    .andExpect(status().isNotFound());
        });
    }

    @Test
    void adminControllerShouldEnforceRbacBatchDelete1016AndDualExport108() throws Exception {
        // 1. 双角色权限隔离：普通用户访问管理后台一律 403 ADMIN_REQUIRED
        mockMvc.perform(get("/api/admin/dashboard")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("ADMIN_REQUIRED"));

        // 2. 仪表盘 & 用户列表筛选排序 & 状态撤权 & 自删/自禁保护
        when(userService.getTotalCount()).thenReturn(8);
        when(articleService.getAllTotalCount()).thenReturn(20);
        when(categoryService.getTotalCount()).thenReturn(4);
        when(articleService.findAll(1, 6)).thenReturn(List.of(sampleArticle(1, "最新文章", 1, 1, 1)));
        mockMvc.perform(get("/api/admin/dashboard")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stats.users").value(8))
                .andExpect(jsonPath("$.data.stats.online").value(greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.data.recentArticles", hasSize(1)));

        PageInfo<User> userPage = new PageInfo<>(List.of(normalUser));
        userPage.setTotal(1L);
        when(userService.findPage("writer", 0, 1, "username", "asc", 1, 15)).thenReturn(userPage);
        mockMvc.perform(get("/api/admin/users")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .param("q", "writer")
                        .param("role", "0")
                        .param("status", "1")
                        .param("sortBy", "username")
                        .param("sortOrder", "asc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].username").value("writer"))
                .andExpect(content().string(not(containsString("password"))));

        // 禁止禁用或删除自己
        mockMvc.perform(put("/api/admin/users/1/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"status\":0}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/admin/users/1")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isForbidden());

        when(userService.updateStatus(7, 0)).thenReturn(true);
        mockMvc.perform(put("/api/admin/users/7/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"status\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value(0));

        // 3. 后台文章组合筛选/列排序/单删 + 10.16 批量删除校验与真实行数返回
        PageInfo<Article> adminArticlePage = new PageInfo<>(List.of(sampleArticle(71, "后台文章", 7, 2, 0)));
        adminArticlePage.setTotal(1L);
        when(articleService.findPageByCondition(0, 2, 7, "后台", "viewCount", "desc", 1, 15))
                .thenReturn(adminArticlePage);
        mockMvc.perform(get("/api/admin/articles")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .param("status", "0")
                        .param("category", "2")
                        .param("userId", "7")
                        .param("q", "后台")
                        .param("sortBy", "viewCount")
                        .param("sortOrder", "desc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value(71));

        when(articleService.delete(71)).thenReturn(true);
        mockMvc.perform(delete("/api/admin/articles/71")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(71));

        mockMvc.perform(post("/api/admin/articles/batch-delete")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"ids\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));

        mockMvc.perform(post("/api/admin/articles/batch-delete")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"ids\":[1, 0]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));

        when(articleService.batchDelete(List.of(3, 1, 3, 999))).thenReturn(2);
        mockMvc.perform(post("/api/admin/articles/batch-delete")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"ids\":[3, 1, 3, 999]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.deleted").value(2));

        // 4. 10.19 后台分类全量统计 + CRUD
        when(categoryService.findAllWithAllArticleCount()).thenReturn(List.of(sampleCategory(1, "技术", 5)));
        mockMvc.perform(get("/api/admin/categories")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].articleCount").value(5));

        when(categoryService.add("新分类", "描述", 2)).thenReturn(null);
        mockMvc.perform(post("/api/admin/categories")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"新分类\",\"description\":\"描述\",\"sortOrder\":2}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.created").value(true));

        Category existingCat = sampleCategory(1, "技术", 5);
        when(categoryService.findById(1)).thenReturn(existingCat);
        when(categoryService.update(any(Category.class))).thenReturn(null);
        mockMvc.perform(put("/api/admin/categories/1")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"技术专栏\",\"description\":\"更新描述\",\"sortOrder\":3}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("技术专栏"));

        when(categoryService.delete(1)).thenReturn(true);
        mockMvc.perform(delete("/api/admin/categories/1")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(1));

        // 5. 10.8 CSV 导出（仅使用 OutputStream，防公式注入）与 Apache POI Excel（.xlsx）双导出
        Article exported = sampleArticle(101, "=HYPERLINK(\"http://evil\")", 1, 1, 1);
        exported.setAuthorNickname("曾润权");
        exported.setCategoryName("JavaEE");
        exported.setViewCount(42);
        exported.setCreateTime(Date.from(Instant.parse("2026-12-21T04:00:00Z")));
        when(articleService.findAll()).thenReturn(List.of(exported));

        MvcResult csvRes = mockMvc.perform(get("/api/admin/articles/export")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", containsString("text/csv")))
                .andExpect(header().string("Content-Disposition", containsString("articles.csv")))
                .andReturn();
        byte[] csvBytes = csvRes.getResponse().getContentAsByteArray();
        assertEquals((byte) 0xEF, csvBytes[0]);
        assertEquals((byte) 0xBB, csvBytes[1]);
        assertEquals((byte) 0xBF, csvBytes[2]);
        String csvBody = new String(csvBytes, 3, csvBytes.length - 3, StandardCharsets.UTF_8);
        assertTrue(csvBody.contains("\"'=HYPERLINK(\"\"http://evil\"\")\""));

        // 严格模拟真实 Servlet 容器：若在 getOutputStream() 后再调用 getWriter() 直接抛 IllegalStateException（10.8 硬核验证）
        HttpServletRequest strictRequest = mock(HttpServletRequest.class);
        when(strictRequest.getAttribute(CurrentPrincipal.REQUEST_ATTRIBUTE)).thenReturn(adminUser);
        HttpServletResponse strictResponse = mock(HttpServletResponse.class);
        ByteArrayOutputStream rawStream = new ByteArrayOutputStream();
        when(strictResponse.getOutputStream()).thenReturn(servletOutputStream(rawStream));
        when(strictResponse.getWriter()).thenThrow(new IllegalStateException("getOutputStream() has already been called"));
        adminController.exportArticles("csv", strictRequest, strictResponse);
        verify(strictResponse, never()).getWriter();
        assertTrue(rawStream.size() > 10);

        // Excel 导出（独立路径与 format=xlsx 参数均可用，可被 POI 完整反解析）
        for (String excelPath : new String[]{"/api/admin/articles/export/excel", "/api/admin/articles/export?format=xlsx"}) {
            MvcResult excelRes = mockMvc.perform(get(excelPath)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Content-Type",
                            containsString("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")))
                    .andExpect(header().string("Content-Disposition", containsString("articles.xlsx")))
                    .andReturn();
            try (XSSFWorkbook workbook = new XSSFWorkbook(
                    new ByteArrayInputStream(excelRes.getResponse().getContentAsByteArray()))) {
                assertEquals("文章列表", workbook.getSheetAt(0).getSheetName());
                assertEquals("=HYPERLINK(\"http://evil\")",
                        workbook.getSheetAt(0).getRow(1).getCell(1).getStringCellValue());
            }
        }

        // 不支持的导出格式 -> 400 VALIDATION_ERROR
        mockMvc.perform(get("/api/admin/articles/export")
                        .param("format", "pdf")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));

        // 10.8 先查库再开流：数据库故障时返回 503 JSON，未写入 Content-Disposition
        when(articleService.findAll())
                .thenThrow(new DataAccessResourceFailureException("db unavailable", new SQLException("down")));
        mockMvc.perform(get("/api/admin/articles/export")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().doesNotExist("Content-Disposition"))
                .andExpect(jsonPath("$.error.code").value("SERVICE_UNAVAILABLE"));
        mockMvc.perform(get("/api/admin/articles/export/excel")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().doesNotExist("Content-Disposition"))
                .andExpect(jsonPath("$.error.code").value("SERVICE_UNAVAILABLE"));
    }

    private static User activeUser(int id, String username, String nickname, int role, Long authVersion) {
        User user = new User();
        user.setId(id);
        user.setUsername(username);
        user.setPassword("$2a$12$hidden-hash");
        user.setNickname(nickname);
        user.setEmail(username + "@example.com");
        user.setRole(role);
        user.setStatus(1);
        user.setAuthVersion(authVersion);
        return user;
    }

    private static Article sampleArticle(int id, String title, int userId, int categoryId, int status) {
        Article article = new Article();
        article.setId(id);
        article.setTitle(title);
        article.setContent("<p>正文内容</p>");
        article.setSummary("摘要");
        article.setUserId(userId);
        article.setCategoryId(categoryId);
        article.setViewCount(10);
        article.setStatus(status);
        article.setAuthorNickname("作者" + userId);
        article.setCategoryName("分类" + categoryId);
        article.setCommentCount(0);
        return article;
    }

    private static Category sampleCategory(int id, String name, int articleCount) {
        Category category = new Category(name, "分类简介");
        category.setId(id);
        category.setSortOrder(1);
        category.setArticleCount(articleCount);
        return category;
    }

    private static String decodeFilenameStar(String header) {
        String prefix = "filename*=UTF-8''";
        int start = header.indexOf(prefix);
        assertTrue(start >= 0, "Content-Disposition 缺少 filename*：" + header);
        return URLDecoder.decode(header.substring(start + prefix.length()), StandardCharsets.UTF_8);
    }

    private static ServletOutputStream servletOutputStream(ByteArrayOutputStream target) {
        return new ServletOutputStream() {
            @Override
            public boolean isReady() {
                return true;
            }

            @Override
            public void setWriteListener(WriteListener writeListener) {
            }

            @Override
            public void write(int b) {
                target.write(b);
            }

            @Override
            public void write(byte[] b, int off, int len) {
                target.write(b, off, len);
            }
        };
    }

    private static void withStorageProperty(Path root, CheckedRunnable action) throws Exception {
        String previous = System.getProperty(UploadStorage.STORAGE_DIRECTORY_PROPERTY);
        System.setProperty(UploadStorage.STORAGE_DIRECTORY_PROPERTY, root.toString());
        try {
            action.run();
        } finally {
            if (previous == null) {
                System.clearProperty(UploadStorage.STORAGE_DIRECTORY_PROPERTY);
            } else {
                System.setProperty(UploadStorage.STORAGE_DIRECTORY_PROPERTY, previous);
            }
        }
    }

    @FunctionalInterface
    private interface CheckedRunnable {
        void run() throws Exception;
    }

    @TestConfiguration
    @EnableWebMvc
    @Import({
            WebMvcConfig.class,
            OpenApiConfig.class,
            GlobalExceptionHandler.class,
            AuthInterceptor.class,
            JwtTokenProvider.class,
            ArticleExportServiceImpl.class,
            AuthController.class,
            HomeController.class,
            CategoryController.class,
            ArticleController.class,
            CommentController.class,
            MeController.class,
            MediaController.class,
            AdminController.class
    })
    static class TestMvcConfig {

        @Bean
        Clock clock() {
            return Clock.fixed(Instant.parse("2026-12-21T10:00:00Z"), ZoneOffset.UTC);
        }

        @Bean
        ObjectMapper objectMapper() {
            ObjectMapper mapper = new ObjectMapper();
            SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX");
            format.setTimeZone(TimeZone.getTimeZone("Asia/Shanghai"));
            mapper.setDateFormat(format);
            return mapper;
        }

        @Bean
        UserService userService() {
            return mock(UserService.class);
        }

        @Bean
        ArticleService articleService() {
            return mock(ArticleService.class);
        }

        @Bean
        CategoryService categoryService() {
            return mock(CategoryService.class);
        }

        @Bean
        MediaUploadService mediaUploadService() {
            return mock(MediaUploadService.class);
        }

        @Bean
        AttachmentDownloadNameService attachmentDownloadNameService() {
            return mock(AttachmentDownloadNameService.class);
        }

        @Bean
        ArticleMapper commentArticleMapper() {
            return mock(ArticleMapper.class);
        }

        @Bean
        CommentMapper commentMapper() {
            return mock(CommentMapper.class);
        }

        @Bean
        CommentService commentService(CommentMapper commentMapper, ArticleMapper commentArticleMapper) {
            // 使用真实 CommentServiceImpl 验证 10.14 权限矩阵与 HtmlUtils.htmlEscape 端到端链路
            return new CommentServiceImpl(commentMapper, commentArticleMapper);
        }

        @Bean
        TokenBlacklistService tokenBlacklistService(Clock clock) {
            return new TokenBlacklistServiceImpl(null, clock, 30);
        }

        @Bean
        OnlineUserService onlineUserService(Clock clock) {
            return new OnlineUserServiceImpl(null, clock, 30, 30);
        }

        @Bean
        MethodValidationPostProcessor methodValidationPostProcessor() {
            return new MethodValidationPostProcessor();
        }
    }
}
