package com.blog.service.impl;

import com.blog.entity.User;
import com.blog.mapper.MediaMapper;
import com.blog.mapper.UserMapper;
import com.blog.service.CacheKeys;
import com.blog.service.CacheService;
import com.blog.service.UserService;
import com.blog.util.HtmlEscapeUtil;
import com.blog.util.PaginationValidator;
import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Objects;

/**
 * 用户服务实现类。
 * <p>
 * 使用 MyBatis {@link UserMapper}、Spring {@link BCryptPasswordEncoder} 与 {@code @Transactional}，
 * 对纯文本昵称/寄语执行 {@link org.springframework.web.util.HtmlUtils#htmlEscape} 防护。
 */
@Service
public class UserServiceImpl implements UserService {

    private static final Logger LOGGER = LoggerFactory.getLogger(UserServiceImpl.class);

    private final UserMapper userMapper;
    private final MediaMapper mediaMapper;
    private final BCryptPasswordEncoder passwordEncoder;
    private final CacheService cacheService;

    @Autowired
    public UserServiceImpl(
            UserMapper userMapper,
            MediaMapper mediaMapper,
            BCryptPasswordEncoder passwordEncoder,
            CacheService cacheService
    ) {
        this.userMapper = Objects.requireNonNull(userMapper, "userMapper 不能为空");
        this.mediaMapper = Objects.requireNonNull(mediaMapper, "mediaMapper 不能为空");
        this.passwordEncoder = Objects.requireNonNull(passwordEncoder, "passwordEncoder 不能为空");
        this.cacheService = Objects.requireNonNull(cacheService, "cacheService 不能为空");
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public String register(String username, String password, String nickname, String email) {
        if (username == null || username.trim().isEmpty()) {
            return "用户名不能为空";
        }
        if (password == null || password.trim().isEmpty()) {
            return "密码不能为空";
        }
        if (nickname == null || nickname.trim().isEmpty()) {
            return "昵称不能为空";
        }

        String trimmedUsername = username.trim();
        if (trimmedUsername.length() < 3 || trimmedUsername.length() > 20) {
            return "用户名长度必须在3-20个字符之间";
        }
        if (!trimmedUsername.matches("^[a-zA-Z0-9_]+$")) {
            return "用户名只能包含字母、数字和下划线";
        }
        if (password.length() < 6 || password.length() > 20) {
            return "密码长度必须在6-20个字符之间";
        }

        String safeNickname = HtmlEscapeUtil.normalizePlainText(nickname);
        if (safeNickname.length() > 50) {
            return "昵称长度不能超过50个字符";
        }
        String safeEmail = email == null ? null : email.trim();
        if (safeEmail != null && safeEmail.isEmpty()) {
            safeEmail = null;
        }
        if (safeEmail != null && safeEmail.length() > 100) {
            return "邮箱长度不能超过100个字符";
        }

        if (userMapper.countByUsername(trimmedUsername) > 0) {
            return "用户名已存在";
        }

        User user = new User(trimmedUsername, passwordEncoder.encode(password), safeNickname, safeEmail);
        user.setRole(0);
        user.setStatus(1);

        int inserted = userMapper.insert(user);
        return inserted > 0 ? null : "注册失败，请稍后重试";
    }

    @Override
    public User login(String username, String password) {
        if (username == null || password == null || password.isEmpty()) {
            return null;
        }
        User user = userMapper.selectByUsername(username);
        if (user == null) {
            return null;
        }
        if (!verifyBcryptPassword(password, user.getPassword())) {
            return null;
        }
        if (!Integer.valueOf(1).equals(user.getStatus())) {
            return null;
        }
        user.setPassword(null);
        return user;
    }

    @Override
    public boolean usernameExists(String username) {
        return username != null
                && !username.trim().isEmpty()
                && userMapper.countByUsername(username.trim()) > 0;
    }

    @Override
    public User findById(Integer id) {
        if (id == null) {
            return null;
        }
        User user = userMapper.selectById(id);
        if (user != null) {
            user.setPassword(null);
        }
        return user;
    }

    @Override
    public User findForSession(Integer id) {
        if (id == null) {
            return null;
        }
        User user = userMapper.selectById(id);
        if (user != null) {
            user.setPassword(null);
        }
        return user;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean updateProfile(User user) {
        if (user == null || user.getId() == null) {
            return false;
        }
        if (user.getNickname() != null) {
            String normalizedNickname = HtmlEscapeUtil.normalizePlainText(user.getNickname());
            if (normalizedNickname.isEmpty() || normalizedNickname.length() > 50) {
                throw new IllegalArgumentException("昵称长度必须在1-50个字符之间");
            }
            user.setNickname(normalizedNickname);
        }
        if (user.getBio() != null) {
            String normalizedBio = HtmlEscapeUtil.normalizeNullablePlainText(user.getBio());
            if (normalizedBio != null && normalizedBio.length() > 200) {
                throw new IllegalArgumentException("个人寄语不能超过200个字符");
            }
            user.setBio(normalizedBio);
        }
        if (user.getEmail() != null) {
            String trimmedEmail = user.getEmail().trim();
            if (trimmedEmail.length() > 100) {
                throw new IllegalArgumentException("邮箱长度不能超过100个字符");
            }
            user.setEmail(trimmedEmail.isEmpty() ? null : trimmedEmail);
        }
        return userMapper.updateProfile(user) > 0;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean updateAvatar(Integer userId, String avatar) {
        if (userId == null) {
            return false;
        }
        return userMapper.updateAvatar(userId, avatar) > 0;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public String changePassword(Integer userId, String oldPassword, String newPassword) {
        if (oldPassword == null || oldPassword.isEmpty()) {
            return "请输入原密码";
        }
        if (newPassword == null || newPassword.length() < 6 || newPassword.length() > 20) {
            return "新密码长度必须在6-20个字符之间";
        }
        User user = userMapper.selectById(userId);
        if (user == null) {
            return "用户不存在";
        }
        if (!verifyBcryptPassword(oldPassword, user.getPassword())) {
            return "原密码错误";
        }
        int updated = userMapper.updatePassword(userId, passwordEncoder.encode(newPassword));
        return updated > 0 ? null : "修改密码失败";
    }

    @Override
    public PageInfo<User> findPage(
            String keyword,
            Integer role,
            Integer status,
            String sortBy,
            String sortOrder,
            int page,
            int pageSize
    ) {
        PaginationValidator.validate(page, pageSize);
        String trimmedKeyword = keyword == null || keyword.trim().isEmpty() ? null : keyword.trim();
        PageHelper.startPage(page, pageSize);
        try {
            List<User> users = userMapper.selectList(trimmedKeyword, role, status, sortBy, sortOrder);
            if (users != null) {
                for (User user : users) {
                    if (user != null) {
                        user.setPassword(null);
                    }
                }
            }
            return new PageInfo<>(users);
        } finally {
            PageHelper.clearPage();
        }
    }

    @Override
    public List<User> findByPage(int page, int pageSize) {
        return findPage(null, null, null, null, null, page, pageSize).getList();
    }

    @Override
    public int getTotalCount() {
        return userMapper.countAll();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean deleteUser(Integer userId) {
        if (userId == null || userId <= 0) {
            return false;
        }
        mediaMapper.deleteAvatarReferencesByUserId(userId);
        int deleted = userMapper.deleteById(userId);
        if (deleted > 0) {
            evictCategoryCachesAfterCommit();
            return true;
        }
        return false;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean updateStatus(Integer userId, Integer status) {
        if (userId == null || status == null) {
            return false;
        }
        return userMapper.updateStatus(userId, status) > 0;
    }

    private boolean verifyBcryptPassword(String rawPassword, String storedHash) {
        if (rawPassword == null || rawPassword.isEmpty() || storedHash == null || storedHash.isEmpty()) {
            return false;
        }
        if (!storedHash.startsWith("$2a$")
                && !storedHash.startsWith("$2b$")
                && !storedHash.startsWith("$2y$")) {
            LOGGER.warn("[UserServiceImpl#verifyBcryptPassword] 拒绝非 BCrypt 格式密码哈希，hashLength={}",
                    storedHash.length());
            return false;
        }
        try {
            return passwordEncoder.matches(rawPassword, storedHash);
        } catch (IllegalArgumentException e) {
            LOGGER.error("[UserServiceImpl#verifyBcryptPassword] BCrypt 密码哈希格式损坏，hashLength={}",
                    storedHash.length(), e);
            return false;
        }
    }

    private void evictCategoryCachesAfterCommit() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    cacheService.deleteByPrefix(CacheKeys.CATEGORY_PREFIX);
                }
            });
        } else {
            cacheService.deleteByPrefix(CacheKeys.CATEGORY_PREFIX);
        }
    }
}
