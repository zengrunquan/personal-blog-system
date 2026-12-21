package com.blog.interceptor;

import com.blog.api.security.CurrentPrincipal;
import com.blog.entity.User;
import com.blog.security.JwtTokenProvider;
import com.blog.service.TokenBlacklistService;
import com.blog.service.UserService;
import com.blog.service.impl.TokenBlacklistServiceImpl;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.exceptions.PersistenceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link AuthInterceptor} 全场景单元测试：
 * 覆盖公开/登录/管理员双角色鉴权、JWT 黑名单注销失效、数据库实时 status/auth_version/role 撤权、
 * 失效令牌访问公开接口降级为访客、OPTIONS 预检放行与数据库故障 503 保护。
 */
class AuthInterceptorTest {

    private static final String TEST_SECRET =
            "interceptor-test-jwt-signing-secret-key-over-32-bytes-2026";

    private MutableClock clock;
    private JwtTokenProvider jwtTokenProvider;
    private TokenBlacklistService tokenBlacklistService;
    private UserService userService;
    private AuthInterceptor interceptor;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(Instant.parse("2026-12-21T10:00:00Z"));
        jwtTokenProvider = new JwtTokenProvider(TEST_SECRET, 3600, clock);
        tokenBlacklistService = new TokenBlacklistServiceImpl(null, clock, 30);
        userService = mock(UserService.class);
        interceptor = new AuthInterceptor(
                jwtTokenProvider,
                tokenBlacklistService,
                userService,
                new ObjectMapper()
        );
    }

    @Test
    void optionsPreflightShouldAlwaysPassWithoutAuthorizationHeader() throws Exception {
        MockHttpServletRequest request = request("OPTIONS", "/api/admin/dashboard", null);
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertTrue(interceptor.preHandle(request, response, new Object()));
        verify(userService, never()).findForSession(7);
    }

    @Test
    void guestShouldReceiveJson401OnProtectedEndpointsAndPassPublicReads() throws Exception {
        String[][] protectedCases = {
                {"GET", "/api/me"},
                {"GET", "/api/me/articles"},
                {"POST", "/api/auth/logout"},
                {"POST", "/api/uploads/images"},
                {"GET", "/api/files/doc.pdf/download"},
                {"DELETE", "/api/comments/9"},
                {"POST", "/api/articles"},
                {"PUT", "/api/articles/12"},
                {"DELETE", "/api/articles/12"},
                {"POST", "/api/articles/12/comments"},
                {"GET", "/api/admin/dashboard"}
        };
        for (String[] testCase : protectedCases) {
            MockHttpServletRequest request = request(testCase[0], testCase[1], null);
            MockHttpServletResponse response = new MockHttpServletResponse();

            assertFalse(interceptor.preHandle(request, response, new Object()),
                    "受保护接口应拦截匿名请求：" + testCase[0] + " " + testCase[1]);
            assertEquals(401, response.getStatus());
            assertTrue(response.getContentAsString().contains("\"code\":\"AUTH_REQUIRED\""));
        }

        String[][] publicCases = {
                {"GET", "/api/home"},
                {"GET", "/api/articles"},
                {"GET", "/api/articles/42"},
                {"GET", "/api/auth/session"}
        };
        for (String[] testCase : publicCases) {
            MockHttpServletRequest request = request(testCase[0], testCase[1], null);
            MockHttpServletResponse response = new MockHttpServletResponse();

            assertTrue(interceptor.preHandle(request, response, new Object()),
                    "公开接口应放行匿名请求：" + testCase[0] + " " + testCase[1]);
            assertNull(CurrentPrincipal.optional(request));
        }
    }

    @Test
    void validNormalUserShouldAccessUserApisButReceive403OnAdminApis() throws Exception {
        User dbUser = activeUser(7, "writer", "最新昵称", 0, 4L);
        String token = jwtTokenProvider.generateToken(dbUser);
        when(userService.findForSession(7)).thenReturn(dbUser);

        MockHttpServletRequest meReq = request("GET", "/api/me", token);
        MockHttpServletResponse meRes = new MockHttpServletResponse();
        assertTrue(interceptor.preHandle(meReq, meRes, new Object()));
        User bound = CurrentPrincipal.optional(meReq);
        assertNotNull(bound);
        assertEquals("最新昵称", bound.getNickname());
        assertEquals(token, CurrentPrincipal.token(meReq));

        MockHttpServletRequest adminReq = request("GET", "/api/admin/dashboard", token);
        MockHttpServletResponse adminRes = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(adminReq, adminRes, new Object()));
        assertEquals(403, adminRes.getStatus());
        assertTrue(adminRes.getContentAsString().contains("\"code\":\"ADMIN_REQUIRED\""));
    }

    @Test
    void validAdminShouldPassNormalizedAdminPaths() throws Exception {
        User admin = activeUser(1, "admin", "管理员", 1, 2L);
        String token = jwtTokenProvider.generateToken(admin);
        when(userService.findForSession(1)).thenReturn(admin);

        MockHttpServletRequest req = request("GET", "//api/admin/", token);
        MockHttpServletResponse res = new MockHttpServletResponse();

        assertTrue(interceptor.preHandle(req, res, new Object()));
        assertNotNull(CurrentPrincipal.optional(req));
        assertTrue(CurrentPrincipal.optional(req).isAdmin());
    }

    @Test
    void blacklistedTokenMustBeRejectedOnProtectedApiAndDowngradedToGuestOnPublicApi() throws Exception {
        User user = activeUser(7, "writer", "写作者", 0, 4L);
        String token = jwtTokenProvider.generateToken(user);
        tokenBlacklistService.blacklist(token, Duration.ofMinutes(30));

        MockHttpServletRequest protectedReq = request("GET", "/api/me", token);
        MockHttpServletResponse protectedRes = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(protectedReq, protectedRes, new Object()));
        assertEquals(401, protectedRes.getStatus());
        assertTrue(protectedRes.getContentAsString().contains("\"code\":\"AUTH_REQUIRED\""));

        MockHttpServletRequest publicReq = request("GET", "/api/articles/42", token);
        MockHttpServletResponse publicRes = new MockHttpServletResponse();
        assertTrue(interceptor.preHandle(publicReq, publicRes, new Object()));
        assertNull(CurrentPrincipal.optional(publicReq), "已注销令牌访问公开接口不得保留身份");
        verify(userService, never()).findForSession(7);
    }

    @Test
    void expiredAndMalformedTokensShouldReturnDistinct401CodesOnProtectedApiAndGuestOnPublicApi()
            throws Exception {
        User user = activeUser(7, "writer", "写作者", 0, 1L);
        String expiredToken = jwtTokenProvider.generateToken(user);
        clock.advanceSeconds(3601);

        MockHttpServletRequest expiredProtected = request("GET", "/api/me", expiredToken);
        MockHttpServletResponse expiredRes = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(expiredProtected, expiredRes, new Object()));
        assertEquals(401, expiredRes.getStatus());
        assertTrue(expiredRes.getContentAsString().contains("\"code\":\"TOKEN_EXPIRED\""));

        MockHttpServletRequest invalidProtected = request("POST", "/api/articles", "bad.token.value");
        MockHttpServletResponse invalidRes = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(invalidProtected, invalidRes, new Object()));
        assertEquals(401, invalidRes.getStatus());
        assertTrue(invalidRes.getContentAsString().contains("\"code\":\"TOKEN_INVALID\""));

        MockHttpServletRequest expiredPublic = request("GET", "/api/auth/session", expiredToken);
        MockHttpServletResponse expiredPublicRes = new MockHttpServletResponse();
        assertTrue(interceptor.preHandle(expiredPublic, expiredPublicRes, new Object()));
        assertNull(CurrentPrincipal.optional(expiredPublic));
    }

    @Test
    void disabledDeletedDemotedOrReenabledAccountMustTakeEffectImmediatelyFromDatabase() throws Exception {
        User issuedAdmin = activeUser(7, "admin7", "原管理员", 1, 4L);
        String tokenA = jwtTokenProvider.generateToken(issuedAdmin);
        String tokenB = jwtTokenProvider.generateToken(issuedAdmin);

        // 1. 管理员被禁用 -> 401 AUTH_REQUIRED（而非 403）
        User disabled = activeUser(7, "admin7", "原管理员", 1, 5L);
        disabled.setStatus(0);
        when(userService.findForSession(7)).thenReturn(disabled);
        MockHttpServletResponse disabledRes = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(request("GET", "/api/admin/dashboard", tokenA), disabledRes, new Object()));
        assertEquals(401, disabledRes.getStatus());
        assertTrue(disabledRes.getContentAsString().contains("\"code\":\"AUTH_REQUIRED\""));

        // 2. 管理员被删除 -> 401 AUTH_REQUIRED
        when(userService.findForSession(7)).thenReturn(null);
        MockHttpServletResponse deletedRes = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(request("GET", "/api/admin/dashboard", tokenA), deletedRes, new Object()));
        assertEquals(401, deletedRes.getStatus());

        // 3. 账号重新启用后 auth_version 递增 -> 多设备旧令牌均永久失效
        when(userService.findForSession(7)).thenReturn(activeUser(7, "admin7", "原管理员", 1, 6L));
        MockHttpServletResponse reenabledResA = new MockHttpServletResponse();
        MockHttpServletResponse reenabledResB = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(request("GET", "/api/me", tokenA), reenabledResA, new Object()));
        assertFalse(interceptor.preHandle(request("GET", "/api/me", tokenB), reenabledResB, new Object()));
        assertEquals(401, reenabledResA.getStatus());
        assertEquals(401, reenabledResB.getStatus());

        // 4. 数据库角色降权为普通用户（auth_version 不变）-> 必须按数据库权威角色返回 403 ADMIN_REQUIRED
        when(userService.findForSession(7)).thenReturn(activeUser(7, "admin7", "普通用户", 0, 4L));
        MockHttpServletResponse demotedRes = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(request("GET", "/api/admin/dashboard", tokenA), demotedRes, new Object()));
        assertEquals(403, demotedRes.getStatus());
        assertTrue(demotedRes.getContentAsString().contains("\"code\":\"ADMIN_REQUIRED\""));
    }

    @Test
    void revokedTokenOnPublicArticleDetailMustContinueAsGuestWithoutPrincipal() throws Exception {
        User user = activeUser(7, "writer", "写作者", 0, 4L);
        String token = jwtTokenProvider.generateToken(user);
        when(userService.findForSession(7)).thenReturn(null);

        MockHttpServletRequest request = request("GET", "/api/articles/42", token);
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertTrue(interceptor.preHandle(request, response, new Object()));
        assertNull(CurrentPrincipal.optional(request), "已撤权令牌访问公开文章详情必须按访客处理，禁止读取草稿");
    }

    @Test
    void databaseLookupFailureMustReturn503AuthCheckUnavailable() throws Exception {
        User user = activeUser(7, "writer", "写作者", 0, 4L);
        String token = jwtTokenProvider.generateToken(user);

        doThrow(new DataAccessResourceFailureException("db down", new SQLException("down")))
                .when(userService).findForSession(7);
        MockHttpServletResponse springDaoRes = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(request("GET", "/api/me", token), springDaoRes, new Object()));
        assertEquals(503, springDaoRes.getStatus());
        assertTrue(springDaoRes.getContentAsString().contains("\"code\":\"AUTH_CHECK_UNAVAILABLE\""));

        doThrow(new PersistenceException("mybatis failure"))
                .when(userService).findForSession(7);
        MockHttpServletResponse mybatisRes = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(request("GET", "/api/articles", token), mybatisRes, new Object()));
        assertEquals(503, mybatisRes.getStatus());
        assertTrue(mybatisRes.getContentAsString().contains("\"code\":\"AUTH_CHECK_UNAVAILABLE\""));
    }

    private static MockHttpServletRequest request(String method, String path, String bearerToken) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        if (bearerToken != null) {
            request.addHeader(HttpHeaders.AUTHORIZATION, JwtTokenProvider.BEARER_PREFIX + bearerToken);
        }
        return request;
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

    private static final class MutableClock extends Clock {
        private Instant current;

        private MutableClock(Instant initial) {
            this.current = initial;
        }

        private void advanceSeconds(long seconds) {
            this.current = this.current.plusSeconds(seconds);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }
}
