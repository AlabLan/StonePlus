package io.github.alablan.stoneplus.host.service.impl;

import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.host.entity.ChangePasswordLog;
import io.github.alablan.stoneplus.host.entity.ChangePasswordSource;
import io.github.alablan.stoneplus.host.entity.CheckResult;
import io.github.alablan.stoneplus.host.mapper.ChangePasswordLogMapper;
import io.github.alablan.stoneplus.host.ops.changepassword.ChangePasswordCommands;
import io.github.alablan.stoneplus.host.service.IChangePasswordLogService;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/**
 * change_password_log 业务实现.
 * <p>
 * 只做三件事: 来源标记 + never 不变量规整 + 布尔列兜底. 业务字段的取值口径全部由调用方
 * (TaskItemWriter / updatePassword) 决定 —— 本层不猜"应该填什么", 免得把两个来源的语义搅在一起.
 *
 * @author Yanglf
 */
@Slf4j
@Service
public class ChangePasswordLogServiceImpl
        extends ServiceImpl<ChangePasswordLogMapper, ChangePasswordLog>
        implements IChangePasswordLogService {

    /**
     * 库内存储密码编辑的策略字面量.
     * <p>
     * 主机侧那份 ({@code CHPASSWD}) 不在这里定义 —— 它由
     * {@link io.github.alablan.stoneplus.host.ops.changepassword.ChangePasswordCommands#STRATEGY_CHPASSWD}
     * 持有, 因为写方 (Operation 的 resultData) 与兜底方 (本类) 用的必须是同一个字符串.
     */
    private static final String STRATEGY_MANUAL_EDIT = "MANUAL_EDIT";

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void recordHostChange(ChangePasswordLog row) {
        if (row == null) return;
        row.setSource(ChangePasswordSource.HOST_SSH);
        if (row.getStrategy() == null) {
            row.setStrategy(ChangePasswordCommands.STRATEGY_CHPASSWD);
        }
        normalizeNeverFlags(row);
        if (row.getVerified() == null) row.setVerified(false);
        if (row.getCiphertextSynced() == null) row.setCiphertextSynced(false);
        if (row.getResult() == null) row.setResult(CheckResult.FAILED);
        save(row);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void recordPlatformStored(String accountId, String ip, Integer port, String username,
                                     String operator, String oldCipher, String newCipher) {
        ChangePasswordLog row = new ChangePasswordLog();
        row.setSource(ChangePasswordSource.PLATFORM_STORED);
        // task_id 恒 NULL: 本路径不经任务系统
        row.setTaskId(null);
        row.setAccountId(accountId);
        // 目标快照: 每一行审计都要能独立说清"哪台机器上的哪个账号", 不依赖账号表还活着
        row.setIp(ip);
        row.setPort(port);
        row.setUsername(username);
        row.setOperator(operator);
        row.setStrategy(STRATEGY_MANUAL_EDIT);
        row.setResult(CheckResult.SUCCESS);
        row.setCategory(null);
        row.setVerified(false);          // 不适用 (没有远端证据可言)
        row.setCiphertextSynced(true);   // 平台密文就是本次写进去的, 必然已同步
        row.setOldPasswordCipher(oldCipher);
        row.setNewPasswordCipher(newCipher);
        // 不碰主机: 过期四列 / command_log / executor 全部 NULL
        row.setBeforeNeverExpire(false);
        row.setAfterNeverExpire(false);
        row.setBeforeExpireTime(null);
        row.setAfterExpireTime(null);
        save(row);
        log.debug("[changePassword] 记录库内存储密码编辑: accountId={}, operator={}", accountId, operator);
    }

    @Override
    public PageResult<ChangePasswordLog> pageByTask(String taskId, int current, int size) {
        Page<ChangePasswordLog> page = new Page<>(normalizeCurrent(current), normalizeSize(size));
        return PageResult.of(baseMapper.selectPageByTask(page, taskId));
    }

    @Override
    public PageResult<ChangePasswordLog> pageByAccount(String accountId, int current, int size,
                                                       Instant dateFrom, Instant dateTo) {
        Page<ChangePasswordLog> page = new Page<>(normalizeCurrent(current), normalizeSize(size));
        return PageResult.of(baseMapper.selectPageByAccount(page, accountId, dateFrom, dateTo));
    }

    @Override
    public ChangePasswordLog detail(String id) {
        if (id == null || id.isBlank()) return null;
        return baseMapper.selectDetailById(id);
    }

    // ============== 私有工具 ==============

    /**
     * never 不变量: {@code never=true ⇒ expire_time 必须 NULL}.
     * <p>
     * 违反时打 warn 并强制置 NULL (而不是抛异常) —— 审计表只追加, 宁可少一个时间戳,
     * 也不要因为一条脏数据把整批改密的审计丢掉. 与 {@code ResetExpiryLogServiceImpl}
     * 的处置口径一致.
     */
    private void normalizeNeverFlags(ChangePasswordLog row) {
        boolean beforeNever = Boolean.TRUE.equals(row.getBeforeNeverExpire());
        row.setBeforeNeverExpire(beforeNever);
        if (beforeNever && row.getBeforeExpireTime() != null) {
            log.warn("[changePassword] before never 不变量违反, 强制置 NULL: accountId={}", row.getAccountId());
            row.setBeforeExpireTime(null);
        }
        boolean afterNever = Boolean.TRUE.equals(row.getAfterNeverExpire());
        row.setAfterNeverExpire(afterNever);
        if (afterNever && row.getAfterExpireTime() != null) {
            log.warn("[changePassword] after never 不变量违反, 强制置 NULL: accountId={}", row.getAccountId());
            row.setAfterExpireTime(null);
        }
    }

    private static int normalizeCurrent(int current) {
        return current <= 0 ? 1 : current;
    }

    private static int normalizeSize(int size) {
        if (size <= 0) return 20;
        return Math.min(size, 200);
    }
}
