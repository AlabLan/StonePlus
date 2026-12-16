package io.github.alablan.stoneplus.process.dto;

/**
 * 监听端口筛选模式 (通用服务清单 page 端口筛选, 2026-11-10).
 * <p>
 * 口径与清单页「监听端口」列渲染对齐 — listening_ports JSON 列 (V11) 底层三态:
 * NULL=未采集, {@code []}=确认无监听, 对象数组=有监听; 非运行行端口被清成 NULL.
 * <strong>UI 口径合并 (2026-11-10): NULL 与 [] 对用户统一显示「未知」, 筛选不再区分</strong>
 * — 用户心智只关心「当前有没有在听」, 采集失败/确认无监听的区分是采集链内部视角
 * (数据层两态保留, 见 {@code ProcessHealthChecker}/{@code ProcessPatternMatcher}).
 * <ul>
 *     <li>{@link #ANY} — 有监听端口 (JSON_LENGTH &gt; 0, NULL 行不命中).</li>
 *     <li>{@link #NONE} — 未知(未监听): 运行中 (ACTIVE) 且 NULL 或 [] — 与列显示一致,
 *     非运行行列上显示「-」, 不参与端口筛选.</li>
 *     <li>{@link #EQ} — 包含指定端口 (需随 {@code port} 传 1-65535, service 校验).</li>
 * </ul>
 * 非法值由 Spring 枚举转换拒绝 (400), 与 {@code LabelMatchMode} 同策略.
 */
public enum PortFilterMode {
    ANY,
    NONE,
    EQ
}
