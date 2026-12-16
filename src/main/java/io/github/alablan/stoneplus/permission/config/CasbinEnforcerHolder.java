package io.github.alablan.stoneplus.permission.config;

import io.github.alablan.stoneplus.permission.adapter.PublishedPolicyAdapter;
import io.github.alablan.stoneplus.permission.adapter.StaticListAdapter;
import io.github.alablan.stoneplus.permission.entity.SysPolicy;
import io.github.alablan.stoneplus.permission.mapper.SysPolicyMapper;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.casbin.jcasbin.main.Enforcer;
import org.casbin.jcasbin.model.Model;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Casbin Enforcer 单例持有器 (SPEC_PERMISSION_SYSTEM §2/§4).
 * <p>
 * jCasbin Enforcer 读多写少; 策略变更 (发布 / 用户-角色变更 / 种子完成) 不走原地
 * {@code loadPolicy} (半态风险), 而是<b>整体构建新 Enforcer + volatile 引用原子替换</b>.
 * <p>
 * 策略量级小 (几十~几百条), 全量重载一次是毫秒级 DB 查询 + 内存构建.
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CasbinEnforcerHolder {

    private static final String MODEL_CONF = "casbin/model.conf";

    private final SysPolicyMapper policyMapper;
    private final String modelText = loadModelText();

    private volatile Enforcer enforcer;

    @PostConstruct
    public void init() {
        reload();
        log.info("[permission] casbin enforcer 初始化完成 (model.conf + PUBLISHED 策略)");
    }

    /**
     * 构建全新 Enforcer 并原子替换 volatile 引用.
     * <p>
     * synchronized 防并发 reload 交替构建; enforce 侧无锁读 volatile.
     */
    public synchronized void reload() {
        this.enforcer = buildEnforcer(null);
    }

    /**
     * 构建一个全新 Enforcer (model.conf + permMatch/evalRule 已注册).
     *
     * @param rows 策略行; null 表示从库加载全部 PUBLISHED 行 (reload 路径),
     *             否则用给定行集 (草稿仿真等一次性 Enforcer, {@code StaticListAdapter})
     */
    public Enforcer buildEnforcer(java.util.List<SysPolicy> rows) {
        Model model = new Model();
        model.loadModelFromText(modelText);
        Enforcer fresh = rows == null
                ? new Enforcer(model, new PublishedPolicyAdapter(policyMapper))
                : new Enforcer(model, new StaticListAdapter(rows));
        fresh.addFunction("permMatch", new PermissionMatchFunction());
        fresh.addFunction("evalRule", new EvalRuleFunction());
        return fresh;
    }

    /**
     * 当前生效的 Enforcer (读侧).
     */
    public Enforcer enforcer() {
        return enforcer;
    }

    /**
     * model.conf 全文 (只读; Policy Inspector 策略视图的模型驱动列来源).
     * 初始化期从 classpath 加载后不再变化, 与 reload 语义无关.
     */
    public String modelText() {
        return modelText;
    }

    /**
     * 便捷判定: sub=u:{userId}, obj=权限点编码, ctx 空.
     * <p>
     * 生产链路 (PermissionChecker) 当前传空 ctx 保持现行为 — 属性判定只影响
     * 带 rule 的策略, no_rule 策略不受 ctx 影响; 仿真/反查走带 ctx 重载.
     */
    public boolean enforce(String userId, String permCode) {
        return enforcer.enforce("u:" + userId, permCode, Map.of());
    }

    /** 带 ABAC 上下文的判定 (仿真 / 反查 / 后续生产链路接 ctx 用). */
    public boolean enforce(String userId, String permCode, Map<String, Object> ctx) {
        return enforcer.enforce("u:" + userId, permCode, ctx == null ? Map.of() : ctx);
    }

    private static String loadModelText() {
        try {
            return new String(new ClassPathResource(MODEL_CONF).getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("读取 casbin/model.conf 失败", e);
        }
    }
}
