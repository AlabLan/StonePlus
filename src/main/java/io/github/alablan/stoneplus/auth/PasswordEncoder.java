package io.github.alablan.stoneplus.auth;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * BCrypt 密码编解码器 (SPEC §5.1).
 * <p>
 * strength = 10 ({@link BCryptPasswordEncoder} 默认).
 * 包装一层 {@code spring-security-crypto} 的 BCrypt, 隐藏框架依赖, 便于单测时 mock.
 *
 * @author Yanglf
 */
@Component
public class PasswordEncoder {

    private final BCryptPasswordEncoder delegate = new BCryptPasswordEncoder();

    /** 明文密码 → BCrypt 编码 (60 字符) */
    public String encode(String rawPassword) {
        return delegate.encode(rawPassword);
    }

    /** 校验明文 vs 已编码密码 */
    public boolean matches(String rawPassword, String encodedPassword) {
        return delegate.matches(rawPassword, encodedPassword);
    }
}