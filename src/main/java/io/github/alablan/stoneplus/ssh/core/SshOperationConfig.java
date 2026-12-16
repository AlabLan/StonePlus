package io.github.alablan.stoneplus.ssh.core;

import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.databind.annotation.JsonTypeIdResolver;

import java.io.Serializable;
import java.util.List;

/**
 * Operation 配置基类.
 * <p>
 * 各 Operation 自定义 config 继承此类. 通过 {@code @JsonTypeInfo} +
 * {@link SshOperationConfigTypeIdResolver} 实现多态反序列化, name → Class 映射
 * 由 {@link SshOperationRegistry} 在启动时提供, 不需要在 config 基类里写
 * {@code @JsonSubTypes}.
 * <p>
 * 新增 Operation: 写 {@code SshOperation} 实现 + config 子类即可, 注册表自动收纳.
 *
 * @author Yanglf
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "@type", visible = true)
@JsonTypeIdResolver(SshOperationConfigTypeIdResolver.class)
public abstract class SshOperationConfig implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 显式指定的目标主机, 为空则由 {@link io.github.alablan.stoneplus.ssh.core.TargetResolver} 解析.
     */
    private List<HostIdentity> identities;

    /** 是否仅查询不执行 (用于前端预览) */
    private boolean dryRun;

    public List<HostIdentity> getIdentities() {
        return identities;
    }

    public void setIdentities(List<HostIdentity> identities) {
        this.identities = identities;
    }

    public boolean isDryRun() {
        return dryRun;
    }

    public void setDryRun(boolean dryRun) {
        this.dryRun = dryRun;
    }
}
