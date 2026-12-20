package com.blog.util;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/**
 * 密码哈希与校验工具。
 * <p>
 * 基于 Spring Security Crypto 的 {@link BCryptPasswordEncoder}（成本因子 12），
 * 每次哈希自动生成随机盐，严禁明文或无盐 MD5 存储密码。
 */
public final class PasswordUtil {

    private static final Logger LOGGER = LoggerFactory.getLogger(PasswordUtil.class);
    private static final int BCRYPT_STRENGTH = 12;
    private static final String BCRYPT_PREFIX = "$2a$";
    private static final BCryptPasswordEncoder ENCODER = new BCryptPasswordEncoder(BCRYPT_STRENGTH);

    private PasswordUtil() {
    }

    /**
     * 使用随机盐生成 BCrypt 密码哈希。
     *
     * @param password 明文密码
     * @return BCrypt 哈希值
     */
    public static String hash(String password) {
        if (password == null || password.isEmpty()) {
            throw new IllegalArgumentException("密码不能为空，无法生成安全哈希");
        }
        return ENCODER.encode(password);
    }

    /**
     * 校验明文密码与已存储的 BCrypt 哈希是否匹配。
     *
     * @param password     明文密码
     * @param passwordHash 已存储的 BCrypt 哈希
     * @return 匹配返回 {@code true}，否则返回 {@code false}
     */
    public static boolean verify(String password, String passwordHash) {
        if (password == null || password.isEmpty() || passwordHash == null || passwordHash.isEmpty()) {
            return false;
        }
        if (!passwordHash.startsWith(BCRYPT_PREFIX)
                && !passwordHash.startsWith("$2b$")
                && !passwordHash.startsWith("$2y$")) {
            LOGGER.warn("[PasswordUtil#verify] 拒绝非 BCrypt 格式的密码哈希，hashLength={}", passwordHash.length());
            return false;
        }
        try {
            return ENCODER.matches(password, passwordHash);
        } catch (IllegalArgumentException e) {
            LOGGER.error("[PasswordUtil#verify] BCrypt 密码哈希格式损坏，hashLength={}", passwordHash.length(), e);
            return false;
        }
    }

    /**
     * 暴露共享的 {@link BCryptPasswordEncoder} 实例供 Spring Bean 复用。
     *
     * @return BCryptPasswordEncoder 实例
     */
    public static BCryptPasswordEncoder encoder() {
        return ENCODER;
    }
}
