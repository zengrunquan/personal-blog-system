package com.blog.service;

import com.blog.entity.User;
import com.blog.mapper.MediaMapper;
import com.blog.mapper.UserMapper;
import com.blog.service.impl.UserServiceImpl;
import com.blog.util.PasswordUtil;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 验证 UserServiceImpl 使用 Spring BCryptPasswordEncoder 与 MyBatis UserMapper 完成密码安全存储与校验。
 */
public class UserServicePasswordMigrationTest {

    @Test
    public void sessionLookupShouldRemovePasswordHashBeforeReturningCurrentUser() {
        User storedUser = createStoredUser(PasswordUtil.hash("SessionPass123"));
        storedUser.setAuthVersion(4L);
        UserMapper userMapper = mock(UserMapper.class);
        when(userMapper.selectById(7)).thenReturn(storedUser);

        User current = createService(userMapper).findForSession(7);

        assertNotNull(current);
        assertNull(current.getPassword());
        assertEquals(Long.valueOf(4L), current.getAuthVersion());
    }

    @Test
    public void registerShouldStoreBcryptPasswordAndNormalizePlainNickname() {
        UserMapper userMapper = mock(UserMapper.class);
        when(userMapper.countByUsername("new_user")).thenReturn(0);
        when(userMapper.insert(any(User.class))).thenReturn(1);
        UserServiceImpl service = createService(userMapper);

        String result = service.register(
                "new_user",
                "StrongPass123!",
                "  Tom & Jerry  ",
                "new@example.com"
        );

        assertNull(result);
        ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
        verify(userMapper).insert(userCaptor.capture());
        assertTrue(PasswordUtil.verify("StrongPass123!", userCaptor.getValue().getPassword()));
        assertEquals("Tom & Jerry", userCaptor.getValue().getNickname());
    }

    @Test
    public void changePasswordShouldVerifyBcryptAndStoreNewBcryptPassword() {
        User storedUser = createStoredUser(PasswordUtil.hash("OldPass123!"));
        UserMapper userMapper = mock(UserMapper.class);
        when(userMapper.selectById(7)).thenReturn(storedUser);
        when(userMapper.updatePassword(eq(7), anyString())).thenReturn(1);
        UserServiceImpl service = createService(userMapper);

        String result = service.changePassword(7, "OldPass123!", "NewPass123!");

        assertNull(result);
        ArgumentCaptor<String> hashCaptor = ArgumentCaptor.forClass(String.class);
        verify(userMapper).updatePassword(eq(7), hashCaptor.capture());
        assertTrue(PasswordUtil.verify("NewPass123!", hashCaptor.getValue()));
    }

    @Test
    public void loginShouldVerifyBcryptAndNotRewritePassword() {
        User storedUser = createStoredUser(PasswordUtil.hash("admin123"));
        UserMapper userMapper = mock(UserMapper.class);
        when(userMapper.selectByUsername("bcrypt-user")).thenReturn(storedUser);
        UserServiceImpl service = createService(userMapper);

        User loggedInUser = service.login("bcrypt-user", "admin123");

        assertNotNull(loggedInUser);
        assertNull("登录成功后不应向上层返回密码哈希", loggedInUser.getPassword());
        verify(userMapper, never()).updatePassword(any(), any());
    }

    @Test
    public void loginShouldRejectUnsaltedMd5Hash() {
        User storedUser = createStoredUser("0192023a7bbd73250516f069df18b500");
        UserMapper userMapper = mock(UserMapper.class);
        when(userMapper.selectByUsername("legacy-user")).thenReturn(storedUser);

        assertNull("无盐 MD5 密码哈希必须被拒绝", createService(userMapper).login("legacy-user", "admin123"));
    }

    private User createStoredUser(String passwordHash) {
        User user = new User();
        user.setId(7);
        user.setUsername("bcrypt-user");
        user.setPassword(passwordHash);
        user.setStatus(1);
        return user;
    }

    private UserServiceImpl createService(UserMapper userMapper) {
        return new UserServiceImpl(
                userMapper,
                mock(MediaMapper.class),
                new BCryptPasswordEncoder(12),
                mock(CacheService.class)
        );
    }
}
