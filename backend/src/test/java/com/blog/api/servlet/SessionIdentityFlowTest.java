package com.blog.api.servlet;

import com.blog.api.security.ApiSecurityFilter;
import com.blog.api.security.CsrfTokenManager;
import com.blog.api.security.SessionIdentity;
import com.blog.entity.Article;
import com.blog.entity.User;
import com.blog.service.ArticleService;
import com.blog.service.CategoryService;
import com.blog.service.CommentService;
import com.blog.service.UserService;
import org.junit.Test;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class SessionIdentityFlowTest {

    @Test
    public void revokedSessionBootstrapMustCreateAnonymousSessionAndNewCsrf() throws Exception {
        UserService users = mock(UserService.class);
        HttpSession oldSession = mock(HttpSession.class);
        HttpSession newSession = mock(HttpSession.class);
        HttpServletRequest request = request("/api/auth/session", "/session", oldSession);
        when(oldSession.getAttribute("loginUser")).thenReturn(new SessionIdentity(7, 4L));
        when(oldSession.getAttribute(CsrfTokenManager.SESSION_KEY)).thenReturn("old-token");
        when(request.getSession(true)).thenReturn(newSession);
        when(users.findForSession(7)).thenReturn(null);
        StringWriter body = new StringWriter();
        HttpServletResponse response = response(body);

        new ApiSecurityFilter(users).doFilter(request, response,
                (req, res) -> new AuthApiServlet(users).doGet(request, response));

        verify(oldSession).invalidate();
        verify(newSession).setAttribute(eq(CsrfTokenManager.SESSION_KEY), anyString());
        assertTrue(body.toString(), body.toString().contains("\"authenticated\":false"));
        assertTrue(body.toString(), body.toString().contains("\"user\":null"));
        assertTrue(body.toString(), body.toString().contains("\"csrfToken\":"));
        assertTrue(body.toString(), !body.toString().contains("old-token"));
    }

    @Test
    public void sessionEndpointMustReturnFreshDatabaseIdentity() throws Exception {
        UserService users = mock(UserService.class);
        HttpSession session = mock(HttpSession.class);
        HttpServletRequest request = request("/api/auth/session", "/session", session);
        when(request.getSession(true)).thenReturn(session);
        when(session.getAttribute("loginUser")).thenReturn(new SessionIdentity(7, 4L));
        when(users.findForSession(7)).thenReturn(user(7, 4L, "新昵称"));
        StringWriter body = new StringWriter();
        HttpServletResponse response = response(body);

        new ApiSecurityFilter(users).doFilter(request, response,
                (req, res) -> new AuthApiServlet(users).doGet(request, response));

        assertTrue(body.toString(), body.toString().contains("\"authenticated\":true"));
        assertTrue(body.toString(), body.toString().contains("新昵称"));
        assertTrue(body.toString(), !body.toString().contains("旧昵称"));
        assertTrue(body.toString(), !body.toString().contains("authVersion"));
    }

    @Test
    public void sessionEndpointMustNotPairOldIdentityWithNewAnonymousToken() throws Exception {
        UserService users = mock(UserService.class);
        HttpSession oldSession = mock(HttpSession.class);
        HttpSession newSession = mock(HttpSession.class);
        HttpServletRequest request = request("/api/auth/session", "/session", oldSession);
        when(oldSession.getAttribute("loginUser")).thenReturn(new SessionIdentity(7, 4L));
        when(users.findForSession(7)).thenReturn(user(7, 4L, "用户"));
        StringWriter body = new StringWriter();
        HttpServletResponse response = response(body);

        new ApiSecurityFilter(users).doFilter(request, response, (req, res) -> {
            // 模拟另一请求在数据库核验完成后撤销旧 Session。
            oldSession.invalidate();
            when(request.getSession(true)).thenReturn(newSession);
            new AuthApiServlet(users).doGet(request, response);
        });

        verify(newSession).setAttribute(eq(CsrfTokenManager.SESSION_KEY), anyString());
        assertTrue(body.toString(), body.toString().contains("\"authenticated\":false"));
        assertTrue(body.toString(), body.toString().contains("\"user\":null"));
    }

    @Test
    public void sessionEndpointMustRecoverWhenSessionExpiresDuringTokenRead() throws Exception {
        UserService users = mock(UserService.class);
        HttpSession oldSession = mock(HttpSession.class);
        HttpSession newSession = mock(HttpSession.class);
        HttpServletRequest request = request("/api/auth/session", "/session", oldSession);
        when(oldSession.getAttribute("loginUser")).thenReturn(new SessionIdentity(7, 4L));
        when(oldSession.getAttribute(CsrfTokenManager.SESSION_KEY))
                .thenThrow(new IllegalStateException("session already invalidated"));
        when(users.findForSession(7)).thenReturn(user(7, 4L, "用户"));
        when(request.getSession(true)).thenReturn(oldSession, newSession);
        StringWriter body = new StringWriter();
        HttpServletResponse response = response(body);

        new ApiSecurityFilter(users).doFilter(request, response,
                (req, res) -> new AuthApiServlet(users).doGet(request, response));

        verify(newSession).setAttribute(eq(CsrfTokenManager.SESSION_KEY), anyString());
        assertTrue(body.toString(), body.toString().contains("\"authenticated\":false"));
        assertTrue(body.toString(), body.toString().contains("\"user\":null"));
    }

    @Test
    public void revokedSessionMustNotReadOwnDraftThroughPublicDetail() throws Exception {
        UserService users = mock(UserService.class);
        ArticleService articles = mock(ArticleService.class);
        HttpSession session = mock(HttpSession.class);
        HttpServletRequest request = request("/api/articles/42", "/42", session);
        when(session.getAttribute("loginUser")).thenReturn(new SessionIdentity(7, 4L));
        when(users.findForSession(7)).thenReturn(null);
        Article draft = new Article();
        draft.setId(42);
        draft.setUserId(7);
        draft.setStatus(0);
        when(articles.findById(42)).thenReturn(draft);
        StringWriter body = new StringWriter();
        HttpServletResponse response = response(body);
        ArticlesApiServlet servlet = new ArticlesApiServlet(articles,
                mock(CategoryService.class), mock(CommentService.class));

        new ApiSecurityFilter(users).doFilter(request, response,
                (req, res) -> servlet.doGet(request, response));

        verify(session).invalidate();
        verify(response).setStatus(HttpServletResponse.SC_NOT_FOUND);
        assertTrue(body.toString(), body.toString().contains("NOT_FOUND"));
    }

    private HttpServletRequest request(String path, String pathInfo, HttpSession session) {
        HttpServletRequest request = mock(HttpServletRequest.class);
        Map<String, Object> attributes = new HashMap<>();
        when(request.getContextPath()).thenReturn("/personal_blog_system_war_exploded");
        when(request.getRequestURI()).thenReturn("/personal_blog_system_war_exploded" + path);
        when(request.getPathInfo()).thenReturn(pathInfo);
        when(request.getMethod()).thenReturn("GET");
        when(request.getSession(false)).thenReturn(session);
        when(request.getAttribute(anyString())).thenAnswer(call -> attributes.get(call.getArgument(0)));
        doAnswer(call -> {
            attributes.put(call.getArgument(0), call.getArgument(1));
            return null;
        }).when(request).setAttribute(anyString(), any());
        return request;
    }

    private HttpServletResponse response(StringWriter body) throws Exception {
        HttpServletResponse response = mock(HttpServletResponse.class);
        when(response.getWriter()).thenReturn(new PrintWriter(body));
        return response;
    }

    private User user(int id, long version, String nickname) {
        User user = new User();
        user.setId(id);
        user.setAuthVersion(version);
        user.setStatus(1);
        user.setNickname(nickname);
        user.setRole(0);
        return user;
    }
}
