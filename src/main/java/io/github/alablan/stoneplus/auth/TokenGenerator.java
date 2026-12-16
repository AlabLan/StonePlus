package io.github.alablan.stoneplus.auth;

import org.springframework.stereotype.Component;

import java.security.SecureRandom;

/**
 * Token 生成器 (SPEC §5.2).
 * <p>
 * 32 字节 SecureRandom → 64 字符 hex. 不可猜, DB 唯一键兜底防碰撞.
 *
 * @author Yanglf
 */
@Component
public class TokenGenerator {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final char[] HEX = "0123456789abcdef".toCharArray();
    private static final int BYTE_COUNT = 32;

    /** 生成新 token, 长度固定 64 字符. */
    public String generate() {
        byte[] bytes = new byte[BYTE_COUNT];
        RANDOM.nextBytes(bytes);
        char[] chars = new char[BYTE_COUNT * 2];
        for (int i = 0; i < BYTE_COUNT; i++) {
            int b = bytes[i] & 0xff;
            chars[i * 2] = HEX[b >>> 4];
            chars[i * 2 + 1] = HEX[b & 0xf];
        }
        return new String(chars);
    }
}