package com.blog.api;

import com.blog.api.security.AuthenticatedSessionManager;
import com.blog.api.security.SessionIdentity;
import com.blog.entity.User;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpSession;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class AuthenticatedSessionManagerTest {

    @Test
    public void loginShouldInvalidateAnonymousSessionAndCreateFreshAuthenticatedSession() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpSession anonymousSession = mock(HttpSession.class);
        HttpSession authenticatedSession = mock(HttpSession.class);
        User user = new User();
        user.setId(7);
        user.setAuthVersion(4L);
        when(request.getSession(false)).thenReturn(anonymousSession);
        when(request.getSession(true)).thenReturn(authenticatedSession);

        HttpSession result = AuthenticatedSessionManager.start(request, user);

        verify(anonymousSession).invalidate();
        ArgumentCaptor<SessionIdentity> identity = ArgumentCaptor.forClass(SessionIdentity.class);
        verify(authenticatedSession).setAttribute(eq("loginUser"), identity.capture());
        assertEquals(Integer.valueOf(7), identity.getValue().getUserId());
        assertEquals(Long.valueOf(4L), identity.getValue().getAuthVersion());
        assertSame(authenticatedSession, result);
    }
}
