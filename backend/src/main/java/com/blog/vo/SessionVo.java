package com.blog.vo;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 当前登录会话状态视图对象。
 * <p>
 * 显式声明 {@code @JsonInclude(ALWAYS)}，保证匿名访客响应始终稳定输出 {@code "user": null} 契约字段。
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public class SessionVo {

    private final boolean authenticated;

    @JsonInclude(JsonInclude.Include.ALWAYS)
    private final UserVo user;

    public SessionVo(boolean authenticated, UserVo user) {
        this.authenticated = authenticated;
        this.user = user;
    }

    public boolean isAuthenticated() {
        return authenticated;
    }

    public UserVo getUser() {
        return user;
    }
}
