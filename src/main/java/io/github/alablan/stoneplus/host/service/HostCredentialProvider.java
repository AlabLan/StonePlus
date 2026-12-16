package io.github.alablan.stoneplus.host.service;

import io.github.alablan.stoneplus.ssh.core.CredentialProvider;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 默认凭据提供器 - 从 host 服务获取解密后的密码.
 * <p>
 * 实现 {@link CredentialProvider} SPI, 由 ssh/core 注入; 业务侧实现放在 host 模块,
 * 保持 ssh-framework 不反向依赖业务包.
 * <p>
 * 不缓存解密后的明文密码: 避免明文密码长期驻留 JVM 堆 (heap dump 泄漏风险),
 * 也避免密码变更后缓存失效需要手动 invalidate 的运维负担. 每次 SSH 连接
 * 触发一次 DB query + AES decrypt, 单次 ~1ms, 相对 SSH 操作本身 (秒级) 可忽略.
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class HostCredentialProvider implements CredentialProvider {

    private final HostCredentialService credentialService;

    @Override
    public String provide(HostIdentity identity) {
        try {
            String decrypted = credentialService.getDecryptedPassword(identity.ip(), identity.user());
            if (decrypted == null) {
                log.warn("未找到主机密码: {}", identity);
            }
            return decrypted;
        } catch (Exception e) {
            log.error("加载密码失败: {}", identity, e);
            return null;
        }
    }
}