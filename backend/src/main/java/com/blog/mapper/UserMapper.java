package com.blog.mapper;

import com.blog.entity.User;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 用户表 MyBatis 数据访问接口。
 * <p>
 * 负责用户注册、认证查询、资料/头像/密码更新、账号状态与认证版本撤权，以及后台多条件筛选与白名单排序。
 * 所有数据库异常均自然上抛，由全局异常处理器统一转换为服务端错误响应。
 */
@Mapper
public interface UserMapper {

    /**
     * 新增用户记录并回填自增主键 ID。
     *
     * @param user 待插入的用户实体
     * @return 受影响行数
     */
    int insert(User user);

    /**
     * 根据主键 ID 查询用户完整信息（包含状态与认证版本号）。
     *
     * @param id 用户 ID
     * @return 用户实体，不存在时返回 {@code null}
     */
    User selectById(@Param("id") Integer id);

    /**
     * 根据唯一用户名查询用户（用于登录校验与重名核对）。
     *
     * @param username 用户名
     * @return 用户实体，不存在时返回 {@code null}
     */
    User selectByUsername(@Param("username") String username);

    /**
     * 统计指定用户名的记录数，用于注册唯一性检查。
     *
     * @param username 用户名
     * @return 匹配记录数
     */
    int countByUsername(@Param("username") String username);

    /**
     * 更新用户基础资料（昵称、邮箱、个人寄语）。
     *
     * @param user 包含 ID 与待更新字段的用户实体
     * @return 受影响行数
     */
    int updateProfile(User user);

    /**
     * 更新用户头像地址。
     *
     * @param userId 用户 ID
     * @param avatar 头像访问 URL
     * @return 受影响行数
     */
    int updateAvatar(@Param("userId") Integer userId, @Param("avatar") String avatar);

    /**
     * 更新用户 BCrypt 密码哈希。
     *
     * @param userId   用户 ID
     * @param password 加密后的新密码哈希
     * @return 受影响行数
     */
    int updatePassword(@Param("userId") Integer userId, @Param("password") String password);

    /**
     * 更新用户启用/禁用状态并在同一语句中原子递增 {@code auth_version}。
     * <p>
     * 递增版本号后，该账号签发的旧令牌将在下一次鉴权核验时立即失效，且重新启用也不会恢复旧令牌。
     *
     * @param userId 用户 ID
     * @param status 目标状态（0-禁用，1-正常）
     * @return 受影响行数
     */
    int updateStatus(@Param("userId") Integer userId, @Param("status") Integer status);

    /**
     * 按主键 ID 删除用户记录。
     *
     * @param id 用户 ID
     * @return 实际删除行数
     */
    int deleteById(@Param("id") Integer id);

    /**
     * 按动态条件筛选并按白名单列排序查询用户列表（配合 PageHelper 完成分页）。
     *
     * @param keyword   关键词（模糊匹配用户名、昵称或邮箱），可为空
     * @param role      角色过滤（0-普通用户，1-管理员），可为空
     * @param status    状态过滤（0-禁用，1-正常），可为空
     * @param sortBy    排序字段白名单键（id/username/nickname/role/status/createTime），可为空
     * @param sortOrder 排序方向（asc/desc，默认 desc），可为空
     * @return 满足条件的用户列表
     */
    List<User> selectList(
            @Param("keyword") String keyword,
            @Param("role") Integer role,
            @Param("status") Integer status,
            @Param("sortBy") String sortBy,
            @Param("sortOrder") String sortOrder
    );

    /**
     * 统计系统注册用户总数。
     *
     * @return 用户总数
     */
    int countAll();

    /**
     * 读取历史媒体回填所需的用户 ID 与头像列。
     *
     * @return 仅包含主键与头像路径的用户列表
     */
    List<User> selectAllForBackfill();
}
