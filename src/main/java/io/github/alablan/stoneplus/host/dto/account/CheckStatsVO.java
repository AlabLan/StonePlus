package io.github.alablan.stoneplus.host.dto.account;

/**
 * 账号 SSH 检测当前快照 VO.
 * <p>
 * 用于 {@code GET /accounts/check-stats} 接口出参. 聚合 {@code host_account} 表的
 * {@code last_check_result} / {@code last_check_category} 字段, 返回实时统计
 * (无时间窗口, 对齐"账号总数" KPI 语义).
 * <p>
 * <strong>字段顺序按业务严重度排</strong> (danger → warning → info), 横向柱状从上到下
 * 对应"最严重的在最上面". 字段顺序与前端 {@code FAILURE_CATEGORY_ORDER} 常量保持
 * 一一对应 (见 {@code stonePlusWeb/src/constants/enums.ts}).
 * <p>
 * <strong>扁平 7 分类 long</strong> (而非 {@code Map<FailureCategory, Long>}) 的原因:
 * springdoc-openapi 对 Map key 类型处理不可预测 — 部分版本会丢失 enum 类型, 生成
 * {@code additionalProperties: true} 完全无 schema. 扁平字段保证 schema 干净,
 * 前端用 enum 常量按顺序取数即可.
 *
 * @author Yanglf
 */
public record CheckStatsVO(
        /** 纳管账号总数 (对齐"账号总数" KPI; 含未校验账号) */
        long totalCount,
        /** 最近一次校验成功的账号数 (last_check_result='SUCCESS') */
        long successCount,
        /** 最近一次校验失败的账号数 (last_check_result='FAILED', = 7 分类计数之和) */
        long failedCount,
        /** 密码错误 (danger — 单次认证失败, 多为密码不正确) */
        long authFailCount,
        /** 网络错误 (danger — 连接层错) */
        long networkErrorCount,
        /** 尝试过多被拒 (danger — 密码连续错误次数过多, sshd 服务端防御性断连) */
        long tooManyAuthFailuresCount,
        /** 密码过期 (warning — 凭据过期) */
        long passwordExpiredCount,
        /** 连接超时 (warning — 网络抖动) */
        long connectTimeoutCount,
        /** 命令超时 (warning — 目标卡死) */
        long commandTimeoutCount,
        /** 未知失败 (info — 需人工归类) */
        long unknownCount
) {}