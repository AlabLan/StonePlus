package io.github.alablan.stoneplus.common.controller;

import io.github.alablan.stoneplus.common.response.Result;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 系统级公共端点 — 用于"特性开关/状态"的轻量探测, 不需要鉴权.
 * <p>
 * 当前端点:
 * <ul>
 *   <li>{@code GET /system/features} — 公共特性开关探测, 用于前端
 *       "功能是否启用" 的预判 (例如 WebShell 硬开关关闭时, 远程终端菜单置灰,
 *       新建会话 dialog 提示"功能暂未启用"). 免鉴权是为了登录前就能展示.</li>
 * </ul>
 * <p>
 * 重要: 这个 controller <b>不依赖</b>任何 WebShell bean (即便 WebShell 硬关闭, 这里
 * 也能正常返回状态). 读取的是 {@link StonePlusProperties} 启动期绑定的配置快照.
 * <p>
 * 未来扩展 (按需添加, 不破坏现有调用):
 * <ul>
 *   <li>{@code GET /system/version} — 后端版本 + git commit</li>
 *   <li>{@code GET /system/health/detail} — 比 /actuator/health 更详细 (DB / Redis / 队列)</li>
 * </ul>
 *
 * @author Yanglf
 */
@Tag(name = "系统公共")
@RestController
@RequestMapping("/system")
@RequiredArgsConstructor
public class SystemController {

    /** 当前端点放在 /system/features, 需要在 AuthFilter 白名单显式列出 */
    public static final String FEATURES_PATH = "/system/features";

    private final StonePlusProperties properties;

    @Operation(summary = "公共特性开关探测 (无鉴权)")
    @GetMapping("/features")
    public Result<Map<String, Object>> features() {
        // 用 LinkedHashMap 保持字段顺序, 给前端一个稳定的可读响应
        Map<String, Object> data = new LinkedHashMap<>();
        // 远程终端 (WebShell) 硬开关 — 后端所有 WebShell bean 已在
        // terminal.enabled=false 时不注册 (/ws/terminal 路径 404),
        // 这里只是同步给前端, 让菜单/按钮能置灰 + 给出明确提示
        data.put("terminalEnabled", properties.getTerminal().isEnabled());
        // 终端并发上限 — 后端按实际配置强制校验 (ShellSessionManager), 前端不再写死数字:
        //   单用户上限口径 = 同一登录用户跨所有主机累计的活跃会话数 (不是按"主机+SSH账号"分组)
        //   全局上限口径 = 单个后端实例内所有用户的活跃会话总数
        data.put("terminalMaxSessionsPerUser", properties.getTerminal().getLimits().getMaxSessionsPerUser());
        data.put("terminalMaxSessions", properties.getTerminal().getLimits().getMaxSessions());
        return Result.ok(data);
    }
}
