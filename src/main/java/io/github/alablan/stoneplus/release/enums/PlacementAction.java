package io.github.alablan.stoneplus.release.enums;

/**
 * 落位动作 (release_item.placement_json.files[].action, SPEC_RELEASE_ROLLBACK_V2 §4).
 * <p>
 * v2 砍掉解包: 场景收敛为「替换 jar 文件」(Tomcat 一批依赖进 lib / fatjar 单 jar),
 * 不再支持 tar.gz 解包落位。
 * {@link #RESTORE_MANIFEST} 仅回滚单出现 (from 为影子/无制品文件但源行有备份 manifest).
 *
 * @author Yanglf
 */
public enum PlacementAction {
    /** 逐文件替换: 删命中旧文件 (按 RESOLVE 清单) + mv -f tmp → 目标名 原子落位 */
    REPLACE_FILE,
    /** 按备份 manifest 原名回放 (尽力恢复 — 只还原被覆盖文件, 新增文件回滚时删除) */
    RESTORE_MANIFEST
}
