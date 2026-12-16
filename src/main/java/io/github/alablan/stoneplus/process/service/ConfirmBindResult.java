package io.github.alablan.stoneplus.process.service;

import io.github.alablan.stoneplus.process.entity.ProcessManaged;

/**
 * confirm-bind / 强绑 (同步) 结果 — {@code POST /process/{id}/confirm-bind} 返回给 Controller 组装 VO.
 * <p>
 * v3 强绑扩展 (2026-09-09): confirm-bind 全状态放开 (兜底恢复追踪), 三种结局统一由
 * {@code message} 承载用户可读说明 (前端直接 toast, 不再拼接 lastChangeCode 枚举名):
 * <ul>
 *     <li>首绑/恢复追踪 (BIND_FIRST, noop=false) — 非 ACTIVE 且 main_pid 为 null</li>
 *     <li>改绑 (BIND_REBIND, noop=false) — ACTIVE 换绑到不同 PID / FAILED 残留 PID 恢复</li>
 *     <li>无操作 (noop=true, 不落库) — ACTIVE 且特征命中的就是当前追踪进程 (对齐探活 ALIVE
 *     不落库防刷屏哲学, 竞态兜底: 前端已在测试结果层预判, 此处只兜"测试后 PID 恰好变化"的窗口)</li>
 * </ul>
 *
 * @param process 绑定后的纳管记录 (no-op 时为绑定前原值)
 * @param noop    true = 无实质操作 (未落库, message 说明原因)
 * @param message 用户可读的结果说明
 */
public record ConfirmBindResult(
        ProcessManaged process,
        boolean noop,
        String message
) {}
