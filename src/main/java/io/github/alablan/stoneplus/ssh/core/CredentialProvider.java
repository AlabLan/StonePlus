package io.github.alablan.stoneplus.ssh.core;

/**
 * 凭据提供器 - 根据 HostIdentity 返回明文密码.
 * <p>
 * 设计模式: Strategy - 允许不同场景使用不同凭据来源:
 * <ul>
 *     <li>生产: 从 DB 读取加密密码并解密</li>
 *     <li>测试: 写死密码</li>
 *     <li>密钥管理: 接入 HashiCorp Vault / 阿里云 KMS</li>
 * </ul>
 * <p>
 * 框架不直接依赖 DB, 由调用方实现.
 *
 * @author Yanglf
 */
@FunctionalInterface
public interface CredentialProvider {

    String provide(HostIdentity identity);

    /** 默认: 抛错 (必须由调用方提供) */
    CredentialProvider EMPTY = identity -> {
        throw new UnsupportedOperationException("未配置 CredentialProvider, 无法为主机 " + identity + " 获取密码");
    };
}
