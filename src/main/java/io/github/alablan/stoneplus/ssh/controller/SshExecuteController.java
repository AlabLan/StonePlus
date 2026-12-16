package io.github.alablan.stoneplus.ssh.controller;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.Result;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.ssh.core.OperationContext;
import io.github.alablan.stoneplus.ssh.core.OperationSummary;
import io.github.alablan.stoneplus.ssh.core.SshOperation;
import io.github.alablan.stoneplus.ssh.core.SshOperationConfig;
import io.github.alablan.stoneplus.ssh.core.SshOperationRegistry;
import io.github.alablan.stoneplus.ssh.core.SshTaskPipeline;
import com.fasterxml.jackson.core.type.TypeReference;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * SSH Operation 通用执行入口 (DEMO).
 * <p>
 * 提供一个最小可用的 HTTP 入口, 演示 SSH 框架的扩展性. 业务场景已迁到
 * {@code task/} 异步系统, 本入口仅用于演示.
 * <p>
 * API:
 * <ul>
 *     <li>{@code GET  /ssh/operations} - 列出所有已注册的 Operation</li>
 *     <li>{@code POST /ssh/execute/{opName}} - 同步执行 Operation</li>
 * </ul>
 * <p>
 * 权限: DEMO 阶段无鉴权, 所有接口公开.
 *
 * @author Yanglf
 */
@Slf4j
@Tag(name = "SSH 执行 (DEMO)")
@RestController
@RequestMapping("/ssh")
@RequiredArgsConstructor
public class SshExecuteController {

    private final SshOperationRegistry registry;
    private final SshTaskPipeline pipeline;

    /**
     * 列出所有已注册的 SSH Operation.
     */
    @Operation(summary = "列出所有已注册的 SSH Operation")
    @GetMapping("/operations")
    public Result<List<String>> listOperations() {
        return Result.ok(registry.names());
    }

    /**
     * 同步执行一个 SSH Operation.
     * <p>
     * Path 参数 {@code opName} 决定调用哪个 Operation (e.g. {@code checkSsh}).
     * Request body 是该 Operation 的 config JSON, 必须含 {@code "@type"} 字段用于 Jackson 多态反序列化.
     *
     * @param opName operation 名 (如 checkSsh)
     * @param body   config JSON
     * @return 该 Operation 的 OperationSummary
     */
    @Operation(summary = "同步执行 SSH Operation")
    @PostMapping("/execute/{opName}")
    public Result<OperationSummary> execute(
            @Parameter(description = "Operation 名, 如 checkSsh")
            @PathVariable String opName,
            @RequestBody Map<String, Object> body) {
        // 1. 提前校验 op 注册, 给 404 友好错误 (Pipeline 不做 op 注册校验 — 只做 config type 校验,
        // 实际 config 类型由 op.configType() 决定, 在 Pipeline 入口校验.
        //    findTyped 内部擦除泛型到 <SshOperationConfig, OperationSummary>, 调用方无需再 cast.
        SshOperation<SshOperationConfig, OperationSummary> op = registry
                .<SshOperationConfig, OperationSummary>findTyped(opName)
                .orElseThrow(() -> new BusinessException(ResultCode.NOT_FOUND,
                        "未注册的 SSH Operation: " + opName + ", 可选: " + registry.names()));

        // 2. 注入 @type, 保证 Jackson 多态反序列化能正确选到 config 子类
        Map<String, Object> payload = new LinkedHashMap<>(body);
        payload.putIfAbsent("@type", opName);

        SshOperationConfig config = JsonUtils.fromJson(
                JsonUtils.toJson(payload),
                new TypeReference<SshOperationConfig>() {});

        OperationContext ctx = OperationContext.system();
        log.info("[{}] 收到执行请求, dryRun={}, identities={}",
                opName, config.isDryRun(),
                config.getIdentities() == null ? 0 : config.getIdentities().size());

        // 3. 走 op bean 路径: framework 入参是一等公民, 调用方拿 op 传入而非字符串
        OperationSummary summary = pipeline.execute(op, config, ctx);
        return Result.ok(summary);
    }
}
