package io.github.alablan.stoneplus.common.util;

import lombok.experimental.UtilityClass;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * AES 加密工具.
 * <p>
 * 算法: AES-128-CBC-PKCS5Padding, key 16 字节, IV 16 字节 (与密钥前 16 字节相同).
 * 密钥从 {@code StonePlusProperties.crypto.aesKey} 注入, 不接受硬编码.
 * <p>
 * <b>密钥稳定性是不可协商的约束</b>: IV 取 {@code keyBytes} (固定 IV, 不是随机 IV),
 * 所以换 key 会让 key 与 IV <b>同时</b>错位 —— 一旦这把 key 参与过加密, 库里所有密文就只认它.
 * <p>
 * 生产事故形态 (2026-09-14 dev 实证): 用 {@code export STONE_PLUS_AES_KEY=$(openssl rand -hex 16)}
 * 起的后端, 期间新建/改密的账号用那把随机 key 加密; 之后换终端重启 (不带该变量) 回落到
 * application.yml 内置默认值 → 那批密文全部解不开, 报 {@code IllegalStateException: AES decrypt failed},
 * cause 是 {@code BadPaddingException: Given final block not properly padded}.
 * 表现为"只是重启了后端, 某账号密码就解不开了, 重新保存一次又好了"。
 * <p>
 * 因此: 排查这类问题时<b>先确认启动用的哪把 key</b> (启动 banner 会打印来源:
 * {@code env:STONE_PLUS_AES_KEY …} vs {@code default(application.yml 内置,仅供本地) …};
 * 或 {@code ps eww -p <pid> | grep STONE_PLUS}), 再去怀疑数据被改坏。
 * 真要换 key, 必须"用旧 key 全量解密 → 换 → 重新加密", 不能只改配置项.
 * <p>
 * <b>启动期已有 fail-fast</b>: {@code CryptoKeyValidator} 在容器 refresh 期间校验密钥
 * 非空 / 长度 32 hex / 全 hex, 不满足直接拒绝启动 —— 不用等到第一次加解密才发现"没配密钥".
 * 本类的 hex 解析与该校验器保持同一口径 (同样 trim, 同样拒绝非 hex).
 *
 * @author Yanglf
 */
@UtilityClass
public class CryptoUtils {

    private static final String AES_ALGO = "AES";
    private static final String AES_CIPHER = "AES/CBC/PKCS5Padding";

    /** 注入 AES key 的环境变量名 (与 application.yml 的 {@code ${STONE_PLUS_AES_KEY:...}} 同源) */
    public static final String KEY_ENV_VAR = "STONE_PLUS_AES_KEY";

    /**
     * 当前 AES key 的来源描述 (如 {@code env:STONE_PLUS_AES_KEY} / {@code default(application.yml 内置,仅供本地)}).
     * <p>
     * <b>只用于日志与排查, 不参与加解密</b>。
     * <p>
     * 收口在这里而不是各处自行判断: 启动 banner 与"密码解密失败"日志都要说明这件事,
     * 两处各写一份必然漂移 —— 而这两处唯一的用途就是"告诉人这次用的是哪把 key",
     * 口径一旦不一致, 就把排查直接带偏。
     */
    public static String keySourceLabel() {
        return System.getenv(KEY_ENV_VAR) != null
                ? "env:" + KEY_ENV_VAR
                : "default(application.yml 内置,仅供本地)";
    }

    public String aesEncrypt(String plain, String keyHex) {
        if (plain == null) return null;
        try {
            byte[] keyBytes = hexToBytes(keyHex);
            SecretKey key = new SecretKeySpec(keyBytes, AES_ALGO);
            IvParameterSpec iv = new IvParameterSpec(keyBytes);
            Cipher cipher = Cipher.getInstance(AES_CIPHER);
            cipher.init(Cipher.ENCRYPT_MODE, key, iv);
            byte[] encrypted = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(encrypted);
        } catch (IllegalStateException e) {
            // 密钥格式错误 (非 hex / 奇数长度) —— 直接抛, 别包成 "AES encrypt failed":
            // 后者会让人以为是数据坏了, 而真实原因是"key 配错了"
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("AES encrypt failed", e);
        }
    }

    public String aesDecrypt(String cipherText, String keyHex) {
        if (cipherText == null) return null;
        try {
            byte[] keyBytes = hexToBytes(keyHex);
            SecretKey key = new SecretKeySpec(keyBytes, AES_ALGO);
            IvParameterSpec iv = new IvParameterSpec(keyBytes);
            Cipher cipher = Cipher.getInstance(AES_CIPHER);
            cipher.init(Cipher.DECRYPT_MODE, key, iv);
            byte[] decrypted = cipher.doFinal(Base64.getDecoder().decode(cipherText));
            return new String(decrypted, StandardCharsets.UTF_8);
        } catch (IllegalStateException e) {
            // 同 aesEncrypt: 密钥格式错误直接抛, 别包装
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("AES decrypt failed", e);
        }
    }

    /**
     * hex 字符串 → 字节数组.
     * <p>
     * <b>先 trim 再解</b>: 密钥来自环境变量, 复制粘贴时带上首尾空格是常事. 不 trim 的话
     * 32 字符的 key 会变成 34 字符 → 17 字节 → {@code SecretKeySpec} 直接抛
     * {@code InvalidKeyException}, 而启动期校验 ({@code CryptoKeyValidator}) 是按 trim 后的
     * 口径判定的 —— 两边不一致就会出现"校验过了但一加密就炸"的假象. 这里 trim 让加解密与
     * 校验对齐.
     * <p>
     * <b>非法 hex 显式报错</b>: {@code Character.digit} 对非 hex 字符返回 -1, 直接参与
     * 位运算会算出"看着正常"的错字节 —— 后果是能加密、能落库, 但以后没人解得开.
     * 这里提前判掉, 与 {@code CryptoKeyValidator} 的口径保持一致.
     *
     * @throws IllegalStateException hex 长度为奇数或含非 hex 字符
     */
    private byte[] hexToBytes(String hex) {
        hex = hex.trim();
        int len = hex.length();
        if (len % 2 != 0) {
            throw new IllegalStateException("AES key 长度非法 (hex 字符数须为偶数): " + len);
        }
        byte[] data = new byte[len / 2];
        for (int i = 0; i < len; i += 2) {
            int hi = Character.digit(hex.charAt(i), 16);
            int lo = Character.digit(hex.charAt(i + 1), 16);
            if (hi < 0 || lo < 0) {
                throw new IllegalStateException("AES key 含非十六进制字符, 位置 " + (i + 1));
            }
            data[i / 2] = (byte) ((hi << 4) + lo);
        }
        return data;
    }
}
