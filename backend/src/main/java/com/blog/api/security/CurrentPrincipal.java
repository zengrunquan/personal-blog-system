package com.blog.api.security;

import com.blog.entity.User;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpSession;

/** 当前请求已由过滤器复核的账号。 */
public final class CurrentPrincipal {

    public static final String REQUEST_ATTRIBUTE = CurrentPrincipal.class.getName() + ".user";
    public static final String SESSION_ATTRIBUTE = CurrentPrincipal.class.getName() + ".session";

    private CurrentPrincipal() {
    }

    public static User optional(HttpServletRequest request) {
        Object user = request.getAttribute(REQUEST_ATTRIBUTE);
        return user instanceof User ? (User) user : null;
    }

    public static boolean belongsTo(HttpServletRequest request, HttpSession session) {
        return session != null && request.getAttribute(SESSION_ATTRIBUTE) == session;
    }
}
