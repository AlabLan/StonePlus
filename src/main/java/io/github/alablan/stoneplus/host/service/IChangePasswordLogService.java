package io.github.alablan.stoneplus.host.service;

import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.host.entity.ChangePasswordLog;

import java.time.Instant;

/**
 * 密码变更日志 (change_password_log) 读写.
 * <p>
 * 单表多源: 主机侧 SSH 改密 (HOST_SSH, 走 task) 与库内存储密码编辑 (PLATFORM_STORED, 不走 task)
 * 共用本服务落库与查询.
 * <p>
 * <strong>不变量</strong> (写库前由实现强制维护, 与 {@code ResetExpiryLogServiceImpl} 同款):
 * <ul>
 *   <li>{@code before_never_expire=true} ⇒ {@code before_expire_time} 必须 NULL</li>
 *   <li>{@code after_never_expire=true} ⇒ {@code after_expire_time} 必须 NULL</li>
 * </ul>
 *
 * @author Yanglf
 */
public interface IChangePasswordLogService {

    /**
     * 落一行主机侧改密记录 (HOST_SSH).
     * <p>
     * 调用方 (TaskItemWriter) 负责填全业务字段; 本方法只做:
     * never 不变量规整 + 布尔列 null 兜底 + {@code source=HOST_SSH} 强制.
     * <p>
     * 幂等性: 不做去重 —— 一次改密动作就是一行审计事实, 重跑产生新行是正确的.
     */
    void recordHostChange(ChangePasswordLog row);

    /**
     * 落一行"库内存储密码编辑"记录 (PLATFORM_STORED).
     * <p>
     * 由账号编辑表单 / 重置密码端点 (即 {@code IHostAccountService.updatePassword}) 同事务调用 ——
     * 这条路径此前<b>零审计记录</b>, 是平台唯一的密码变更黑洞.
     * <p>
     * 不经任务系统 (task_id 恒 NULL), 不碰主机 (过期四列 + command_log 恒 NULL),
     * {@code ciphertext_synced=1} (平台密文就是本次写进去的), {@code verified=0} (不适用).
     * <p>
     * 目标快照列 ({@code ip / port / username}) 仍然照填:<b>它们是每一行审计的坐标</b> ——
     * 只按 accountId 记的话, 账号删除后这行就再也说不清"改的是哪台机器上的谁"; 而
     * 查询/展示侧 (账号改密历史) 也要与 HOST_SSH 行同构, 不该出现"库内那几行 ip 是空的".
     *
     * @param accountId 目标账号 ID
     * @param ip        目标主机 IP (快照)
     * @param port      SSH 端口 (快照; 取 host.sshPort)
     * @param username  目标账号用户名 (快照)
     * @param operator  操作人 (SecurityContext 当前登录用户; 无上下文时兜底 system)
     * @param oldCipher 变更前平台持有的密文 (调用方在 update 前读出)
     * @param newCipher 变更后的新密文
     */
    void recordPlatformStored(String accountId, String ip, Integer port, String username,
                              String operator, String oldCipher, String newCipher);

    /** 按任务分页 (任务详情用; 排除两列密文与 command_log) */
    PageResult<ChangePasswordLog> pageByTask(String taskId, int current, int size);

    /** 按账号分页 (账号详情·改密历史; 两个来源都返回; 排除两列密文与 command_log); dateFrom/dateTo 按 create_time 半开区间过滤, null = 不限制 */
    PageResult<ChangePasswordLog> pageByAccount(String accountId, int current, int size,
                                                Instant dateFrom, Instant dateTo);

    /**
     * 单条详情 (含 command_log, 仍排除两列密文); 不存在返回 null.
     */
    ChangePasswordLog detail(String id);
}
