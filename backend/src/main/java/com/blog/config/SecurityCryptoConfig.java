package com.blog.config;

import com.blog.util.PasswordUtil;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/**
 * 密码加密组件配置。
 * <p>
 * 将成本因子为 12 的 {@link BCryptPasswordEncoder} 注册为 Spring Bean，供业务 Service 通过构造器注入使用。
 */
@Configuration
public class SecurityCryptoConfig {

    /**
     * 注册共享的 BCrypt 密码编码器。
     *
     * @return {@link BCryptPasswordEncoder} 实例
     */
    @Bean
    public BCryptPasswordEncoder bCryptPasswordEncoder() {
        return PasswordUtil.encoder();
    }
}
