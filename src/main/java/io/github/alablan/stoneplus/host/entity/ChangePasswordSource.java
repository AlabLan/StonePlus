package io.github.alablan.stoneplus.host.entity;

import com.baomidou.mybatisplus.annotation.EnumValue;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 密码变更来源 — 区分"远端真的改了"与"只改了平台存的那份密文".
 * <p>
 * 单表多源 ({@code change_password_log}) 的判据列. 两个来源的运维含义完全不同:
 * <ul>
 *   <li>{@link #HOST_SSH} — 平台 SSH 上去跑 {@code chpasswd}, 远端 {@code /etc/shadow}
 *       与平台密文<b>都</b>变了; 走 task 系统 (task_id 非空), 有 shadow 指纹证据 (verified)</li>
 *   <li>{@link #PLATFORM_STORED} — 账号编辑表单 / 重置密码只改了平台库里的密文,
 *       <b>远端密码没动</b>; 不经任务系统 (task_id NULL), verified 恒 0 (不适用)</li>
 * </ul>
 * 用户看到"改了密码"却登录不上时, 第一件事就是看 source —— PLATFORM_STORED 行意味着
 * 平台记的和主机上的已经不一致了 (典型成因: 有人绕过平台在主机上改过密码).
 *
 * @author Yanglf
 */
public enum ChangePasswordSource {

    /** 主机侧 SSH 改密 (changePassword op) */
    HOST_SSH,
    /** 库内存储密码编辑 (账号编辑表单 / 重置密码端点) */
    PLATFORM_STORED;

    @EnumValue
    @JsonValue
    private final String code;

    ChangePasswordSource() {
        this.code = name();
    }

    public String getCode() {
        return code;
    }
}
