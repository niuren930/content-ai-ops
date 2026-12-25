package com.contentaiops.platform.infrastructure.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

@Configuration
/** 提供密码散列等基础安全组件。 */
public class SecurityConfig {
    /** 创建 BCrypt 密码编码器，注册和登录均使用同一编码策略。 */
    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
