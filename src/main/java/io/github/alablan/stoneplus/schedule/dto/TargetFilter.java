package io.github.alablan.stoneplus.schedule.dto;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;

import java.util.List;

/**
 * 定时任务目标过滤四态 (与手动 ops 的全选/指定/标签入口同构, Jackson 序列化即 DB JSON):
 * <ul>
 *   <li>{@code {"mode":"ALL"}} — 全集, 语义由 op_name 决定 (checkSsh/getExpireTime/resetExpiry 取全量可检查账号,
 *       collectHostInfo 取需要采集的主机)</li>
 *   <li>{@code {"mode":"SPECIFY","ids":[...]}} — 显式指定目标 (账号 ID / 主机 ID, 语义由 op_name 决定)</li>
 *   <li>{@code {"mode":"LABEL","labelIds":[...]}} — 按标签选目标 (OR 语义): 账号类 op 用账号标签,
 *       collectHostInfo 用主机标签, 语义由 op_name 决定; 触发时标签下无目标 → 空集 → SKIPPED</li>
 *   <li>{@code {"mode":"EXPIRING_WITHIN","expireWithinDays":7}} — 临期账号 (仅 resetExpiry 延期 op):
 *       触发时解析全量可检查账号中 {@code password_expire_time} 在未来 N 天内 (含已过期) 的账号,
 *       永不过期 (NULL) 排除; 基于最近一次 getExpireTime 快照 (杨总定稿: 信任快照, 不特判 expire_pending —
 *       chage -d 幂等无害; 查/校验 op 无临期业务场景, 后端 Service 校验收紧)</li>
 *   <li>{@code {"mode":"SERVICE_REFERENCED"}} — 服务引用账号 (仅 checkSsh op): 触发时实时重算当前被
 *       process_managed 引用的账号 (动态目标, 非固定名单), 专跑 SSH 登录校验以 refresh 存密有效性信号。
 *       <b>不排除 DISABLED 主机下的账号</b> (D3, 与全量检测有意不同); 孤儿 id 静默忽略。无需额外字段</li>
 * </ul>
 *
 * @author Yanglf
 */
public record TargetFilter(TargetMode mode, List<String> ids, Integer expireWithinDays, List<String> labelIds) {

    /** 目标模式 */
    public enum TargetMode {
        ALL, SPECIFY, LABEL, EXPIRING_WITHIN, SERVICE_REFERENCED
    }

    /** 两参兼容构造 (旧调用点, 等价于 expireWithinDays=null, labelIds=null) */
    public TargetFilter(TargetMode mode, List<String> ids) {
        this(mode, ids, null, null);
    }

    /** 三参兼容构造 (旧调用点, 等价于 labelIds=null) */
    public TargetFilter(TargetMode mode, List<String> ids, Integer expireWithinDays) {
        this(mode, ids, expireWithinDays, null);
    }

    /**
     * 紧凑构造器: SPECIFY 模式 ids 必须非空, LABEL 模式 labelIds 必须非空,
     * EXPIRING_WITHIN 模式 expireWithinDays 必须 1-365 (否则创建调度时即报错, 不等到触发);
     * SERVICE_REFERENCED 模式无需额外字段, 只校验 mode 非 null。
     * <p>
     * 与模式无关的组件应传 null; 若客户端多传则忽略 (序列化只输出对应态).
     * <p>
     * 反序列化兼容: 老 JSON ({@code {"mode":"SPECIFY","ids":[...]}}) 缺 labelIds 字段 →
     * Jackson 按 record 组件 null 处理, 各模式校验不受影响.
     */
    public TargetFilter {
        if (mode == null) {
            throw new BusinessException(ResultCode.SCHEDULE_TARGET_INVALID,
                    "mode 必填 (ALL / SPECIFY / LABEL / EXPIRING_WITHIN / SERVICE_REFERENCED)");
        }
        if (mode == TargetMode.SPECIFY && (ids == null || ids.isEmpty())) {
            throw new BusinessException(ResultCode.SCHEDULE_TARGET_INVALID, "SPECIFY 模式 ids 不能为空");
        }
        if (mode == TargetMode.LABEL && (labelIds == null || labelIds.isEmpty())) {
            throw new BusinessException(ResultCode.SCHEDULE_TARGET_INVALID, "LABEL 模式 labelIds 不能为空");
        }
        if (mode == TargetMode.EXPIRING_WITHIN
                && (expireWithinDays == null || expireWithinDays < 1 || expireWithinDays > 365)) {
            throw new BusinessException(ResultCode.SCHEDULE_TARGET_INVALID,
                    "EXPIRING_WITHIN 模式 expireWithinDays 必填 (1-365)");
        }
    }

    /** 全量模式快捷构造 */
    public static TargetFilter all() {
        return new TargetFilter(TargetMode.ALL, null);
    }

    /** 指定模式快捷构造 (调用方保证 ids 非空) */
    public static TargetFilter specify(List<String> ids) {
        return new TargetFilter(TargetMode.SPECIFY, ids);
    }

    /** 标签模式快捷构造 (调用方保证 labelIds 非空) */
    public static TargetFilter label(List<String> labelIds) {
        return new TargetFilter(TargetMode.LABEL, null, null, labelIds);
    }

    /** 临期模式快捷构造 (调用方保证 days 1-365) */
    public static TargetFilter expiringWithin(int days) {
        return new TargetFilter(TargetMode.EXPIRING_WITHIN, null, days);
    }

    /** 服务引用账号模式快捷构造 (动态目标, 无需额外字段) */
    public static TargetFilter serviceReferenced() {
        return new TargetFilter(TargetMode.SERVICE_REFERENCED, null);
    }
}
