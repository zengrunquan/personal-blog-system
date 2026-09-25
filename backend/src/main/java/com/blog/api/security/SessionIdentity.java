package com.blog.api.security;

import java.io.Serializable;
import java.util.Objects;

/** Session 只保留撤权核验所需的稳定身份和版本，用户资料每次从数据库读取。 */
public final class SessionIdentity implements Serializable {

    private static final long serialVersionUID = 1L;

    private final Integer userId;
    private final Long authVersion;

    public SessionIdentity(Integer userId, Long authVersion) {
        this.userId = Objects.requireNonNull(userId, "用户 ID 不能为空");
        this.authVersion = Objects.requireNonNull(authVersion, "会话版本不能为空");
    }

    public Integer getUserId() {
        return userId;
    }

    public Long getAuthVersion() {
        return authVersion;
    }
}
