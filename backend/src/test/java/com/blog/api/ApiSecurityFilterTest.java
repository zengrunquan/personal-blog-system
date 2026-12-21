package com.blog.api;

import com.blog.api.security.ApiSecurityFilter;
import com.blog.api.security.CsrfTokenManager;
import com.blog.api.security.SessionIdentity;
import com.blog.entity.User;
import com.blog.service.UserService;
import org.junit.Before;
import org.junit.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import javax.servlet.FilterChain;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.sql.SQLException;

import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class ApiSecurityFilterTest {

    private ApiSecurityFilter filter;
    private HttpServletRequest request;
    private HttpServletResponse response;
    private FilterChain chain;
    private HttpSession session;
    private StringWriter body;
    private UserService userService;

    @Before
    public void setUp() throws Exception {
        userService = mock(UserService.class);
        filter = new ApiSecurityFilter(userService);
        request = mock(HttpServletRequest.class);
        response = mock(HttpServletResponse.class);
        chain = mock(FilterChain.class);
        session = mock(HttpSession.class);
        body = new StringWriter();
        when(response.getWriter()).thenReturn(new PrintWriter(body));
        when(request.getContextPath()).thenReturn("/personal_blog_system_war_exploded");
    }

    @Test
    public void guestShouldReceiveJson401ForMeEndpoint() throws Exception {
        when(request.getMethod()).thenReturn("GET");
        when(request.getRequestURI()).thenReturn(
                "/personal_blog_system_war_exploded/api/me"
        );
        when(request.getSession(false)).thenReturn(null);

        filter.doFilter(request, response, chain);

        verify(response).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        verify(chain, never()).doFilter(request, response);
        assertTrue(body.toString().contains("AUTH_REQUIRED"));
    }

    @Test
    public void normalUserShouldReceiveJson403ForAdminEndpoint() throws Exception {
        User user = activeUser(0, 0L);
        when(userService.findForSession(7)).thenReturn(user);
        when(request.getMethod()).thenReturn("GET");
        when(request.getRequestURI()).thenReturn(
                "/personal_blog_system_war_exploded/api/admin/dashboard"
        );
        when(request.getSession(false)).thenReturn(session);
        when(session.getAttribute("loginUser")).thenReturn(identity(user));

        filter.doFilter(request, response, chain);

        verify(response).setStatus(HttpServletResponse.SC_FORBIDDEN);
        assertTrue(body.toString().contains("ADMIN_REQUIRED"));
    }

    @Test
    public void writeRequestWithoutCsrfShouldBeRejected() throws Exception {
        User user = activeUser(0, 0L);
        when(request.getMethod()).thenReturn("POST");
        when(request.getRequestURI()).thenReturn(
                "/personal_blog_system_war_exploded/api/articles"
        );
        when(request.getSession(false)).thenReturn(session);
        when(session.getAttribute("loginUser")).thenReturn(identity(user));
        when(session.getAttribute(CsrfTokenManager.SESSION_KEY)).thenReturn("known");
        when(userService.findForSession(7)).thenReturn(user);
        when(request.getHeader(CsrfTokenManager.HEADER_NAME)).thenReturn(null);

        filter.doFilter(request, response, chain);

        verify(response).setStatus(HttpServletResponse.SC_FORBIDDEN);
        assertTrue(body.toString().contains("CSRF_INVALID"));
    }

    @Test
    public void concurrentSessionRevocationDuringCsrfCheckMustNotThrow() throws Exception {
        User user = activeUser(0, 4L);
        setAuthenticatedRequest("POST", "/api/articles", session, user);
        when(userService.findForSession(7)).thenReturn(user);
        when(session.getAttribute(CsrfTokenManager.SESSION_KEY))
                .thenThrow(new IllegalStateException("session already invalidated"));
        when(request.getHeader(CsrfTokenManager.HEADER_NAME)).thenReturn("known-token");

        filter.doFilter(request, response, chain);

        verify(response).setStatus(HttpServletResponse.SC_FORBIDDEN);
        verify(chain, never()).doFilter(request, response);
        assertTrue(body.toString().contains("CSRF_INVALID"));
    }

    @Test
    public void publicReadShouldPassWithoutSession() throws Exception {
        when(request.getMethod()).thenReturn("GET");
        when(request.getRequestURI()).thenReturn(
                "/personal_blog_system_war_exploded/api/articles"
        );

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
    }

    @Test
    public void disabledAdminMustNotReachAdminEndpoint() throws Exception {
        User user = activeUser(1, 0L);
        user.setStatus(0);
        when(request.getMethod()).thenReturn("GET");
        when(request.getRequestURI()).thenReturn(
                "/personal_blog_system_war_exploded/api/admin/dashboard"
        );
        when(request.getSession(false)).thenReturn(session);
        when(session.getAttribute("loginUser")).thenReturn(identity(user));
        when(userService.findForSession(7)).thenReturn(user);

        filter.doFilter(request, response, chain);

        verify(response).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        verify(chain, never()).doFilter(request, response);
        verify(session).invalidate();
        assertTrue(body.toString().contains("AUTH_REQUIRED"));
    }

    @Test
    public void databaseDisabledUserMustRevokePreviouslyActiveSession() throws Exception {
        User current = activeUser(0, 5L);
        current.setStatus(0);
        setAuthenticatedRequest("GET", "/api/me", session, activeUser(0, 4L));
        when(userService.findForSession(7)).thenReturn(current);

        filter.doFilter(request, response, chain);

        verify(response).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        verify(session).invalidate();
        verify(chain, never()).doFilter(request, response);
    }

    @Test
    public void deletedAdminMustLoseOldAdminSession() throws Exception {
        setAuthenticatedRequest("GET", "/api/admin/dashboard", session, activeUser(1, 4L));
        when(userService.findForSession(7)).thenReturn(null);

        filter.doFilter(request, response, chain);

        verify(response).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        verify(session).invalidate();
        verify(chain, never()).doFilter(request, response);
    }

    @Test
    public void adminAuthorizationMustUseCurrentDatabaseRole() throws Exception {
        setAuthenticatedRequest("GET", "/api/admin/dashboard", session, activeUser(1, 4L));
        when(userService.findForSession(7)).thenReturn(activeUser(0, 4L));

        filter.doFilter(request, response, chain);

        verify(response).setStatus(HttpServletResponse.SC_FORBIDDEN);
        verify(session, never()).invalidate();
        verify(chain, never()).doFilter(request, response);
    }

    @Test
    public void reenabledAccountMustNotRestoreOldSession() throws Exception {
        setAuthenticatedRequest("GET", "/api/me", session, activeUser(0, 4L));
        when(userService.findForSession(7)).thenReturn(activeUser(0, 6L));

        filter.doFilter(request, response, chain);

        verify(response).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        verify(session).invalidate();
        verify(chain, never()).doFilter(request, response);
    }

    @Test
    public void twoOldSessionsMustBothBeRejectedAfterVersionChange() throws Exception {
        HttpSession secondSession = mock(HttpSession.class);
        setAuthenticatedRequest("GET", "/api/me", session, activeUser(0, 4L));
        when(userService.findForSession(7)).thenReturn(activeUser(0, 6L));
        filter.doFilter(request, response, chain);

        HttpServletRequest secondRequest = mock(HttpServletRequest.class);
        when(secondRequest.getContextPath()).thenReturn("/personal_blog_system_war_exploded");
        when(secondRequest.getRequestURI()).thenReturn(
                "/personal_blog_system_war_exploded/api/me");
        when(secondRequest.getMethod()).thenReturn("GET");
        when(secondRequest.getSession(false)).thenReturn(secondSession);
        when(secondSession.getAttribute("loginUser"))
                .thenReturn(identity(activeUser(0, 4L)));
        filter.doFilter(secondRequest, response, chain);

        verify(session).invalidate();
        verify(secondSession).invalidate();
        verify(chain, never()).doFilter(request, response);
        verify(chain, never()).doFilter(secondRequest, response);
    }

    @Test
    public void lookupFailureMustReturnServiceErrorWithoutRevokingSession() throws Exception {
        setAuthenticatedRequest("GET", "/api/me", session, activeUser(0, 4L));
        when(userService.findForSession(7))
                .thenThrow(new DataAccessResourceFailureException("database unavailable", new SQLException("down")));

        filter.doFilter(request, response, chain);

        verify(response).setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
        verify(session, never()).invalidate();
        verify(chain, never()).doFilter(request, response);
        assertTrue(body.toString().contains("AUTH_CHECK_UNAVAILABLE"));
    }

    @Test
    public void publicReadMustContinueAsGuestAfterRevokingOldSession() throws Exception {
        setAuthenticatedRequest("GET", "/api/articles", session, activeUser(0, 4L));
        when(userService.findForSession(7)).thenReturn(null);

        filter.doFilter(request, response, chain);

        verify(session).invalidate();
        verify(chain).doFilter(request, response);
    }

    @Test
    public void legacyUserSnapshotMustBeInvalidatedWithoutLookup() throws Exception {
        setAuthenticatedRequest("GET", "/api/me", session, activeUser(0, 4L));
        when(session.getAttribute("loginUser")).thenReturn(new User());

        filter.doFilter(request, response, chain);

        verify(response).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        verify(session).invalidate();
        verify(chain, never()).doFilter(request, response);
        verify(userService, never()).findForSession(7);
    }

    private User activeUser(int role, long version) {
        User user = new User();
        user.setId(7);
        user.setRole(role);
        user.setStatus(1);
        user.setAuthVersion(version);
        return user;
    }

    private SessionIdentity identity(User user) {
        return new SessionIdentity(user.getId(), user.getAuthVersion());
    }

    private void setAuthenticatedRequest(String method, String path, HttpSession userSession, User user) {
        when(request.getMethod()).thenReturn(method);
        when(request.getRequestURI()).thenReturn("/personal_blog_system_war_exploded" + path);
        when(request.getSession(false)).thenReturn(userSession);
        when(userSession.getAttribute("loginUser")).thenReturn(identity(user));
    }
}
