package com.blog.service;

import com.blog.dao.UserDao;
import com.blog.entity.User;
import com.blog.service.impl.UserServiceImpl;
import com.blog.util.PasswordUtil;
import org.junit.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class UserServicePasswordMigrationTest {

    @Test
    public void sessionLookupShouldRemovePasswordHashBeforeReturningCurrentUser() {
        User storedUser = createStoredUser(PasswordUtil.hash("SessionPass123"));
        storedUser.setAuthVersion(4L);
        UserDao userDao = createUserDao((proxy, method, args) ->
                "findForSession".equals(method.getName()) ? storedUser
                        : defaultValue(method.getReturnType()));

        User current = createService(userDao).findForSession(7);

        assertNotNull(current);
        assertNull(current.getPassword());
        assertEquals(Long.valueOf(4L), current.getAuthVersion());
    }

    @Test
    public void registerShouldStoreBcryptPassword() {
        AtomicReference<User> insertedUser = new AtomicReference<>();
        UserDao userDao = createUserDao((proxy, method, args) -> {
            if ("existsByUsername".equals(method.getName())) {
                return false;
            }
            if ("insert".equals(method.getName())) {
                insertedUser.set((User) args[0]);
                return true;
            }
            return defaultValue(method.getReturnType());
        });
        UserServiceImpl service = createService(userDao);

        String result = service.register(
                "new_user",
                "StrongPass123!",
                "新用户",
                "new@example.com"
        );

        assertNull(result);
        assertNotNull(insertedUser.get());
        assertTrue(PasswordUtil.verify("StrongPass123!", insertedUser.get().getPassword()));
    }

    @Test
    public void changePasswordShouldVerifyBcryptAndStoreNewBcryptPassword() {
        User storedUser = createStoredUser(PasswordUtil.hash("OldPass123!"));
        AtomicReference<String> updatedHash = new AtomicReference<>();
        UserDao userDao = createUserDao((proxy, method, args) -> {
            if ("findById".equals(method.getName())) {
                return storedUser;
            }
            if ("updatePassword".equals(method.getName())) {
                updatedHash.set((String) args[1]);
                return true;
            }
            return defaultValue(method.getReturnType());
        });
        UserServiceImpl service = createService(userDao);

        String result = service.changePassword(7, "OldPass123!", "NewPass123!");

        assertNull(result);
        assertTrue(PasswordUtil.verify("NewPass123!", updatedHash.get()));
    }

    @Test
    public void loginShouldVerifyBcryptAndNotRewritePassword() {
        User storedUser = createStoredUser(PasswordUtil.hash("admin123"));
        AtomicInteger updateCount = new AtomicInteger();
        UserDao userDao = createUserDao((proxy, method, args) -> {
            if ("findByUsername".equals(method.getName())) {
                return storedUser;
            }
            if ("updatePassword".equals(method.getName())) {
                updateCount.incrementAndGet();
                return true;
            }
            return defaultValue(method.getReturnType());
        });
        UserServiceImpl service = createService(userDao);

        User loggedInUser = service.login("bcrypt-user", "admin123");

        assertNotNull(loggedInUser);
        assertNull("登录成功后不应向上层返回密码哈希", loggedInUser.getPassword());
        assertEquals("BCrypt 哈希登录不应重复写回密码", 0, updateCount.get());
    }

    @Test
    public void loginShouldRejectUnsaltedMd5Hash() {
        User storedUser = createStoredUser("0192023a7bbd73250516f069df18b500");
        UserDao userDao = createUserDao((proxy, method, args) ->
                "findByUsername".equals(method.getName()) ? storedUser
                        : defaultValue(method.getReturnType()));

        assertNull("无盐 MD5 密码哈希必须被拒绝", createService(userDao).login("legacy-user", "admin123"));
    }

    private User createStoredUser(String passwordHash) {
        User user = new User();
        user.setId(7);
        user.setUsername("bcrypt-user");
        user.setPassword(passwordHash);
        user.setStatus(1);
        return user;
    }

    private UserDao createUserDao(InvocationHandler invocationHandler) {
        return (UserDao) Proxy.newProxyInstance(
                UserDao.class.getClassLoader(),
                new Class<?>[]{UserDao.class},
                invocationHandler
        );
    }

    private UserServiceImpl createService(UserDao userDao) {
        return new UserServiceImpl(userDao);
    }

    private Object defaultValue(Class<?> returnType) {
        if (returnType == boolean.class) {
            return false;
        }
        if (returnType == int.class) {
            return 0;
        }
        return null;
    }
}
