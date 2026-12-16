package io.github.alablan.stoneplus.distribution.service;

import io.github.alablan.stoneplus.distribution.entity.FileDistItem;
import io.github.alablan.stoneplus.distribution.enums.FileDistSrcType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 最终落位路径语义回归 (2026-10-16 用户报障锁定).
 * <p>
 * 旧实现目录模式对 dst_path 再取一层 parentOf, 导致目标路径最后一段被无视、
 * 目录落到其祖父目录下 (用户填 /home/appuser/dist-test2, 实际落到 /home/appuser/abac)。
 * 现行语义 (2026-10-16 统一): 两种模式 dst_path 都 = 目标父目录,
 * 最终落位 = {dst_path}/{目标名称 || 源名称}, 文件模式由此获得改名能力。
 *
 * @author Yanglf
 */
class FileDistRowExecutorTest {

    private FileDistItem item(FileDistSrcType type, String dstPath, String dstName, String srcPath) {
        FileDistItem item = new FileDistItem();
        item.setSrcType(type);
        item.setDstPath(dstPath);
        item.setDstName(dstName);
        item.setSrcPath(srcPath);
        return item;
    }

    @Test
    @DisplayName("目录模式: dst_path 即目标父目录, 最终落位 = dst_path/源目录名 (报障场景回归)")
    void dirMode_dstPathIsParent() {
        FileDistItem item = item(FileDistSrcType.DIR, "/home/appuser/dist-test2", null, "/opt/data/abac");
        assertThat(FileDistRowExecutor.targetPathOf(item)).isEqualTo("/home/appuser/dist-test2/abac");
    }

    @Test
    @DisplayName("目录模式: 目标名称填了则按其改名落位")
    void dirMode_dstNameRename() {
        FileDistItem item = item(FileDistSrcType.DIR, "/home/appuser", "dist-test2", "/opt/data/abac");
        assertThat(FileDistRowExecutor.targetPathOf(item)).isEqualTo("/home/appuser/dist-test2");
    }

    @Test
    @DisplayName("目录模式: dst_path 带尾斜杠不产生双斜杠")
    void dirMode_trailingSlash() {
        FileDistItem item = item(FileDistSrcType.DIR, "/home/appuser/dist-test2/", null, "/a/abac");
        assertThat(FileDistRowExecutor.targetPathOf(item)).isEqualTo("/home/appuser/dist-test2/abac");
    }

    @Test
    @DisplayName("文件模式: dst_path = 目标父目录, 留空 = 源文件名 (统一语义)")
    void fileMode_dstPathIsParent() {
        FileDistItem item = item(FileDistSrcType.FILE, "/data/release", null, "/data/pkg/app.tar.gz");
        assertThat(FileDistRowExecutor.targetPathOf(item)).isEqualTo("/data/release/app.tar.gz");
    }

    @Test
    @DisplayName("文件模式: 目标名称填了则改名落位 (统一语义新增能力)")
    void fileMode_dstNameRename() {
        FileDistItem item = item(FileDistSrcType.FILE, "/data/release", "app-v2.tar.gz", "/data/pkg/app.tar.gz");
        assertThat(FileDistRowExecutor.targetPathOf(item)).isEqualTo("/data/release/app-v2.tar.gz");
    }
}
