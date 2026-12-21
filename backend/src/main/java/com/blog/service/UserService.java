package com.blog.service;

import com.blog.entity.User;
import com.github.pagehelper.PageInfo;

import java.util.List;

/**
 * 用户服务接口。
 */
public interface UserService {

    /**
     * 用户注册（使用 BCrypt 加密密码并对昵称执行 HTML 转义）。
     *
     * @param username 用户名
     * @param password 密码（明文）
     * @param nickname 昵称
     * @param email    邮箱
     * @return 校验或业务失败消息，成功返回 {@code null}
     */
    String register(String username, String password, String nickname, String email);

    /**
     * 用户登录校验（仅接受 BCrypt 哈希且账号须为启用状态）。
     *
     * @param username 用户名
     * @param password 密码（明文）
     * @return 登录成功返回已清空密码字段的用户对象，失败返回 {@code null}
     */
    User login(String username, String password);

    /**
     * 查询用户名是否已经存在，供注册表单做无副作用校验。
     *
     * @param username 用户名
     * @return 已存在返回 {@code true}
     */
    boolean usernameExists(String username);

    /**
     * 根据主键 ID 查询用户（不返回密码哈希）。
     *
     * @param id 用户 ID
     * @return 用户对象，不存在返回 {@code null}
     */
    User findById(Integer id);

    /**
     * 查询当前认证主体的权威账号状态（含 {@code status} 与 {@code authVersion}）；数据库故障向上抛出。
     *
     * @param id 用户 ID
     * @return 已清空密码的用户实体，不存在返回 {@code null}
     */
    User findForSession(Integer id);

    /**
     * 更新用户基础资料（昵称、邮箱、个人寄语）。
     *
     * @param user 用户对象
     * @return 是否更新成功
     */
    boolean updateProfile(User user);

    /**
     * 更新用户头像地址。
     *
     * @param userId 用户 ID
     * @param avatar 头像访问 URL
     * @return 是否更新成功
     */
    boolean updateAvatar(Integer userId, String avatar);

    /**
     * 修改当前用户密码。
     *
     * @param userId      用户 ID
     * @param oldPassword 原密码（明文）
     * @param newPassword 新密码（明文）
     * @return 失败消息，成功返回 {@code null}
     */
    String changePassword(Integer userId, String oldPassword, String newPassword);

    /**
     * 按动态条件筛选并按白名单列排序分页查询用户列表（管理后台使用）。
     *
     * @param keyword   关键词（用户名/昵称/邮箱模糊匹配），可为空
     * @param role      角色过滤，可为空
     * @param status    状态过滤，可为空
     * @param sortBy    排序字段白名单键，可为空
     * @param sortOrder 排序方向（asc/desc），可为空
     * @param page      页码（1–100000）
     * @param pageSize  每页条数（1–100）
     * @return PageHelper 分页结果（所有用户已脱敏清空密码字段）
     */
    PageInfo<User> findPage(
            String keyword,
            Integer role,
            Integer status,
            String sortBy,
            String sortOrder,
            int page,
            int pageSize
    );

    /**
     * 获取用户列表（分页）。
     *
     * @param page     当前页码
     * @param pageSize 每页数量
     * @return 用户列表
     */
    List<User> findByPage(int page, int pageSize);

    /**
     * 获取用户总数。
     *
     * @return 用户总数
     */
    int getTotalCount();

    /**
     * 删除用户并清理其头像媒体引用（管理员功能，外键级联删除其文章与评论）。
     *
     * @param userId 用户 ID
     * @return 是否删除成功
     */
    boolean deleteUser(Integer userId);

    /**
     * 更新用户启用/禁用状态并原子递增认证版本号（使旧令牌即时失效）。
     *
     * @param userId 用户 ID
     * @param status 目标状态（0-禁用，1-正常）
     * @return 是否更新成功
     */
    boolean updateStatus(Integer userId, Integer status);
}
