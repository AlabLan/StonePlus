package io.github.alablan.stoneplus.host.service;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.common.util.CryptoUtils;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 主机凭据服务 - 提供解密后的明文密码.
 * <p>
 * 由 {@code HostCredentialProvider} 调用, 业务层不应直接使用.
 * <p>
 * 设计: 独立 Service 避免循环依赖, 保持层次清晰.
 *
 * @author Yanglf
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class HostCredentialService {

    private final HostAccountMapper accountMapper;
    private final StonePlusProperties properties;

    /**
     * SSH 框架主入口: 通过 (ip, user) 查账号并解密密码.
     * <p>
     * 返回 null 表示未找到, 业务层应决定是否抛异常.
     * <p>
     * ⚠️ <b>null 有两种成因, 别只往"账号不存在"上想</b>: ① 账号确实查不到 / 密码列为空;
     * ② 账号在, 但密码<b>解密失败</b> (密钥变过 —— 见 {@link #decrypt} 与 {@link CryptoUtils}).
     * 后者在业务层通常表现为"SSH 连不上 / 无法获取账号密码", 极易被误判成网络或凭据错误,
     * 排查时先看日志里有没有 {@code 密码解密失败}。
     */
    public String getDecryptedPassword(String ip, String user) {
        HostAccount account = accountMapper.selectByIpAndUsername(ip, user);
        if (account == null || account.getPassword() == null) {
            return null;
        }
        return decrypt(account.getPassword());
    }

    /** 通过 (ip, user) 查账号实体 (不解密) */
    public HostAccount findAccount(String ip, String user) {
        return accountMapper.selectByIpAndUsername(ip, user);
    }

    /**
     * 明文密码 → 密文; 在此统一执行密码输入规范化与非空校验.
     * <p>
     * <strong>本方法是密码落库的唯一收口点</strong> —— 全部写入路径都经由它:
     * 手动创建 / 快速创建 / 更新账号 / 重置密码 (均在 {@code HostAccountServiceImpl})
     * 以及 Excel 批量导入 ({@code AccountImportServiceImpl.processOneRow})。
     * <p>
     * 规范化放在这里而不是分散到各 DTO: 一处定义即覆盖全部入口, 未来新增写入路径
     * 自动继承; 放在 DTO 则需逐入口复制, 且必然漂移 —— 批量导入与手动创建此前就
     * 因为这一点而行为不一致 (导入 trim, 手动不 trim), 是同一份密码两条链路结果
     * 不同的直接原因。
     * <p>
     * 两个职责:
     * <ol>
     *   <li><strong>去除首尾"空白类"字符</strong> —— 粘贴密码时常带入首尾空格, 该值会
     *       原样加密并用于 SSH 认证导致登录持续失败; 且 SSH 层"用户名错"与"密码错"
     *       同为 {@code Permission denied}, 从界面上无法区分, 极难定位。判定用
     *       {@link #isBlankChar(char)}, <strong>比 {@link String#trim()} 与
     *       {@link String#strip()} 都宽</strong>: {@code trim()} 只去 {@code <= U+0020};
     *       {@code strip()} 能去全角空格 U+3000 但漏掉 NBSP U+00A0。只有取
     *       {@code isWhitespace || isSpaceChar} 的并集, 才能覆盖 U+0020 / U+3000 /
     *       U+00A0 / U+2007 / U+202F 等全部"看起来是空白"的字符。</li>
     *   <li><strong>规范化后为空则拒绝</strong> ({@link ResultCode#HOST_ACCOUNT_PASSWORD_BLANK})。
     *       实测 {@code CryptoUtils.aesEncrypt("")} 会正常返回一个密文而不报错, 不拦就会
     *       静默落库一个"空密码"账号。</li>
     * </ol>
     * <p>
     * <strong>null 与空串语义刻意不同</strong>: {@code null} 表示"没有密码", 原样返回
     * (更新账号依赖它表达"本次不改密码"); 空串 / 纯空白表示"调用方给了个空密码",
     * 属错误, 直接抛异常。
     * <p>
     * 只作用于写入方向 —— {@link #decrypt(String)} 保持原样返回, 不做反向处理
     * (否则"查看密码"会把库里真实值显示错, 反而更难排查)。
     *
     * @param plain 明文密码; null 原样透传
     * @throws BusinessException 密码为空或仅含空白字符 ({@code HOST_ACCOUNT_PASSWORD_BLANK})
     */
    public String encrypt(String plain) {
        if (plain == null) return null;
        String normalized = stripBlankChars(plain);
        if (normalized.isEmpty()) {
            throw new BusinessException(ResultCode.HOST_ACCOUNT_PASSWORD_BLANK);
        }
        return CryptoUtils.aesEncrypt(normalized, properties.getCrypto().getAesKey());
    }

    /** 去除首尾"空白类"字符; 内部空白是密码的一部分, 保留不动 */
    private static String stripBlankChars(String s) {
        int start = 0;
        int end = s.length();
        while (start < end && isBlankChar(s.charAt(start))) start++;
        while (end > start && isBlankChar(s.charAt(end - 1))) end--;
        return s.substring(start, end);
    }

    /**
     * 是否为"看起来是空白"的字符.
     * <p>
     * {@link Character#isWhitespace(char)} 覆盖 U+0020 / TAB / 换行 / U+3000 等;
     * {@link Character#isSpaceChar(char)} 额外覆盖 Unicode 空格分隔符 (Zs) 里的
     * NBSP U+00A0 / FIGURE SPACE U+2007 / NARROW NBSP U+202F。取并集。
     */
    private static boolean isBlankChar(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c);
    }

    /**
     * 密文 → 明文.
     * <p>
     * <b>失败不抛异常, 返回 null</b> —— 调用方会把 null 当作"拿不到密码"继续走各自的失败分支,
     * 所以这里的日志是整个链路上唯一的现场记录。
     * <p>
     * ⚠️ 见到 {@code AES decrypt failed} (cause 为 {@code BadPaddingException}) 时,
     * <b>先确认这次启动用的是哪把 AES key</b>, 再去怀疑密文被改坏 ——
     * 主机密码是 AES-128-CBC 且 IV 固定取 key 本身, 换过 key 会让库里<b>全部</b>密文一次性失效。
     * 典型症状: "只是重启了后端, 某账号密码就解不开了, 重新保存一次又好了"
     * (重存只是给那条记录换成当前这把 key, 不是修好了历史数据)。
     * 详见 {@link CryptoUtils} 类注释。
     */
    public String decrypt(String encrypted) {
        if (encrypted == null) return null;
        try {
            return CryptoUtils.aesDecrypt(encrypted, properties.getCrypto().getAesKey());
        } catch (Exception e) {
            // 现场信息直接写进日志: 这条 error 是整条链路上唯一的解密失败记录, 而它的两种成因
            // (密钥变过 / 单条数据损坏) 处置方式完全不同 —— 不把判据摆出来, 排查会从网络层绕一圈.
            log.error("密码解密失败 — 当前 AES key 来源: {}。"
                            + "排查口径: 若这是重启后才出现的, 且把该账号密码重新保存一次即恢复, "
                            + "基本可断定两次启动用的不是同一把 key "
                            + "(IV 固定取 key, key 一变则 key 与 IV 同时错位, 库里全部密文一次性失效)。"
                            + "请对比两次启动 banner 的 AES Key 行确认; "
                            + "恢复历史数据须用旧 key 解密后再以当前 key 重新加密 (或把 key 换回旧值)。"
                            + "详见 CryptoUtils 类注释。",
                    CryptoUtils.keySourceLabel(), e);
            return null;
        }
    }

    /** 通过 HostIdentity 构建, port 由 SSH 框架从 host.ssh_port 取 */
    public HostIdentity toIdentity(HostAccount account, int port) {
        return new HostIdentity(account.getIp(), account.getUsername(), port);
    }
}