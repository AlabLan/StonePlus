package io.github.alablan.stoneplus.permission.service;

/**
 * 幂等播种 (SPEC_PERMISSION_SYSTEM §7):
 * <ol>
 *     <li>sys_role 播种 4 内置角色 (GUEST/USER/POWER_USER/ADMIN, builtin=1)</li>
 *     <li>g 继承链 3 行: r:USER→r:GUEST / r:POWER_USER→r:USER / r:ADMIN→r:POWER_USER</li>
 *     <li>p 策略: 37 点按目录 builtin 列展开 (授予最低角色, 通配不展开)</li>
 *     <li>存量用户 g: user.role → u:{id}→r:{role} (已存在跳过)</li>
 * </ol>
 * 全部 "查存在 → 缺则插", 重启幂等.
 *
 * @author Yanglf
 */
public interface IPermissionSeedService {

    /** 全量播种 (幂等). 完成后调用方负责 Enforcer reload. */
    void seedAll();
}
