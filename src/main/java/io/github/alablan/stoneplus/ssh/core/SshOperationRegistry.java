package io.github.alablan.stoneplus.ssh.core;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * SshOperation 注册表 - Factory.
 * <p>
 * 启动时自动收集所有 {@code @Component} 实现的 {@link SshOperation},
 * 通过 {@link #find(String)} / {@link #findRequired(String)} 按名字获取, 同时把
 * name → Class 映射绑定给 {@link SshOperationConfigTypeIdResolver} 供 Jackson 多态反序列化使用.
 * <p>
 * <b>命名约定</b>:
 * <ul>
 *   <li>{@code find(name)} — Optional, 用于需要"未注册也是合法状态"的场景
 *       (例如 {@code TaskServiceImpl.submit} 校验 op 注册, 想给友好错误)</li>
 *   <li>{@code findRequired(name)} — 抛 {@link IllegalStateException},
 *       用于"op 必须存在"的硬约束场景 (例如 {@code GenericTaskWorker} 从 task 表
 *       反查 op 执行, 不存在就是数据/代码不一致)</li>
 * </ul>
 *
 * @author Yanglf
 */
@Slf4j
@Component
public class SshOperationRegistry {

    /** name -> Operation, 保持注册顺序 */
    private final Map<String, SshOperation<?, ?>> operations = new LinkedHashMap<>();

    @Autowired
    public SshOperationRegistry(List<SshOperation<?, ?>> operations) {
        for (SshOperation<?, ?> op : operations) {
            String name = op.name();
            if (this.operations.containsKey(name)) {
                throw new IllegalStateException("重复的 SshOperation name: " + name
                        + " (" + op.getClass().getName()
                        + " vs " + this.operations.get(name).getClass().getName() + ")");
            }
            this.operations.put(name, op);
            log.info("注册 SshOperation: {} -> {}", name, op.getClass().getSimpleName());
        }
        // 把自身引用绑定给 TypeIdResolver, 让 Jackson 反序列化
        // SshOperationConfig 时能查 name → Class. 必须在所有 Operation 注册完成后调用.
        SshOperationConfigTypeIdResolver.bindRegistry(this);
    }

    /** 安全获取, 用于 "未注册也是合法状态" 的场景 */
    public Optional<SshOperation<?, ?>> find(String name) {
        return Optional.ofNullable(operations.get(name));
    }

    /**
     * 强制获取. 找不到抛 {@link IllegalStateException} —
     * 用于 "op 必须存在" 的硬约束场景 (e.g. Worker 从 task 表反查 op 执行).
     * <p>
     * 异常类型选 {@link IllegalStateException} (而非 {@link IllegalArgumentException}),
     * 表达这是"系统状态/数据不一致", 不是"调用方传错参数".
     */
    public SshOperation<?, ?> findRequired(String name) {
        SshOperation<?, ?> op = operations.get(name);
        if (op == null) {
            throw new IllegalStateException("未注册的 SshOperation: " + name
                    + ", 可选: " + operations.keySet());
        }
        return op;
    }

    /**
     * 安全获取 + 强类型擦除. 用于调用方需要 {@code SshOperation<C, R>} 而不是
     * {@code SshOperation<?, ?>} 的场景 (避免调用方自己写 unchecked cast).
     * <p>
     * 典型用例: {@code SshExecuteController} 从 URL path 参数反查 op bean 后传给
     * {@link SshTaskPipeline#execute}. 类型擦除到 {@code <SshOperationConfig, OperationSummary>}
     * 基类是因为 {@link SshTaskPipeline#execute} 的泛型参数 {@code C/R} 在调用点不可见 —
     * 实际配置的具体子类由 {@code op.configType()} 决定, 在 Pipeline 入口的
     * {@code isInstance(config)} 早校验保证类型正确.
     * <p>
     * unchecked cast 只擦泛型到基类, 不丢类型信息. 运行时如果 op 实际期望的 config 类型
     * 与传入不一致, 由 {@link SshTaskPipeline#execute} 的
     * {@code op.configType().isInstance(config)} 早抛 {@link IllegalArgumentException}.
     */
    @SuppressWarnings("unchecked")
    public <C extends SshOperationConfig, R extends OperationSummary>
    Optional<SshOperation<C, R>> findTyped(String name) {
        return Optional.ofNullable(operations.get(name))
                .map(op -> (SshOperation<C, R>) op);
    }

    /**
     * 强制获取 + 强类型擦除. 同 {@link #findTyped} 但找不到抛 {@link IllegalStateException}.
     * <p>
     * 典型用例: {@code GenericTaskWorker} 从 {@code task.op_name} 列反查 op bean,
     * op 必须存在 (DB 数据与代码注册表必须一致), 直接拿强类型 op 调
     * {@link SshTaskPipeline#execute}.
     */
    @SuppressWarnings("unchecked")
    public <C extends SshOperationConfig, R extends OperationSummary>
    SshOperation<C, R> findRequiredTyped(String name) {
        SshOperation<?, ?> op = operations.get(name);
        if (op == null) {
            throw new IllegalStateException("未注册的 SshOperation: " + name
                    + ", 可选: " + operations.keySet());
        }
        return (SshOperation<C, R>) op;
    }

    /** 所有 operation 名称 */
    public List<String> names() {
        return List.copyOf(operations.keySet());
    }

    /** 所有 operation (只读) */
    public Collection<SshOperation<?, ?>> all() {
        return Collections.unmodifiableCollection(operations.values());
    }

    /** 获取某个 Operation 的配置类型, 用于 JSON 反序列化 */
    public Class<?> getConfigType(String name) {
        return findRequired(name).configType();
    }
}
