package com.blog.vo;

/**
 * JWT 登录成功令牌响应视图对象。
 */
public class AuthTokenVo {

    private final String token;
    private final long expiresIn;
    private final UserVo user;

    public AuthTokenVo(String token, long expiresIn, UserVo user) {
        this.token = token;
        this.expiresIn = expiresIn;
        this.user = user;
    }

    public String getToken() {
        return token;
    }

    public long getExpiresIn() {
        return expiresIn;
    }

    public UserVo getUser() {
        return user;
    }
}
