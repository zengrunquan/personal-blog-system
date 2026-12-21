package com.blog.vo;

import com.fasterxml.jackson.annotation.JsonIgnore;

import java.util.Date;

/**
 * 对外展示的用户视图对象。
 * <p>
 * 显式剔除 {@code password} 哈希与内部 {@code authVersion}，从结构上阻断敏感字段泄漏。
 */
public class UserVo {

    private Integer id;
    private String username;
    private String nickname;
    private String email;
    private String avatar;
    private String bio;
    private Integer role;
    private Integer status;
    private Date createTime;

    public UserVo() {
    }

    public UserVo(
            Integer id,
            String username,
            String nickname,
            String email,
            String avatar,
            String bio,
            Integer role,
            Integer status,
            Date createTime
    ) {
        this.id = id;
        this.username = username;
        this.nickname = nickname;
        this.email = email;
        this.avatar = avatar;
        this.bio = bio;
        this.role = role;
        this.status = status;
        this.createTime = createTime;
    }

    public Integer getId() {
        return id;
    }

    public void setId(Integer id) {
        this.id = id;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getNickname() {
        return nickname;
    }

    public void setNickname(String nickname) {
        this.nickname = nickname;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getAvatar() {
        return avatar;
    }

    public void setAvatar(String avatar) {
        this.avatar = avatar;
    }

    public String getBio() {
        return bio;
    }

    public void setBio(String bio) {
        this.bio = bio;
    }

    public Integer getRole() {
        return role;
    }

    public void setRole(Integer role) {
        this.role = role;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }

    public Date getCreateTime() {
        return createTime;
    }

    public void setCreateTime(Date createTime) {
        this.createTime = createTime;
    }

    @JsonIgnore
    public boolean isAdmin() {
        return role != null && role == 1;
    }
}
