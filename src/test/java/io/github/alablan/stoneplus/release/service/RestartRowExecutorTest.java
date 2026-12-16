package io.github.alablan.stoneplus.release.service;

import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransport;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransportFactory;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.host.mapper.HostMapper;
import io.github.alablan.stoneplus.process.service.IProcessManagedService;
import io.github.alablan.stoneplus.process.service.internal.ProcessHealthChecker;
import io.github.alablan.stoneplus.process.service.internal.ProcessPatternMatcher;
import io.github.alablan.stoneplus.release.entity.ReleaseItem;
import io.github.alablan.stoneplus.release.enums.ReleaseItemStatus;
import io.github.alablan.stoneplus.release.mapper.ReleaseItemMapper;
import io.github.alablan.stoneplus.release.mapper.ReleaseTaskMapper;
import io.github.alablan.stoneplus.release.support.ReleaseCommandLog;
import io.github.alablan.stoneplus.release.support.ReleaseSnapshots;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 重启行执行器 I12 行内补偿测试 (评审 P0: 版本改名场景).
 * <p>
 * 核心回归: 备份清单记命中旧名 (app-1.0.jar), 落位清单记制品新名 (app-2.0.jar),
 * 旧实现按 name 配对必然失配 → 旧文件不恢复 + 新文件残留 = 半新半旧.
 * 修复后按 fr.willBackupNames 配对: 删新名 + cp -p 回旧名, 零命中新增只删不恢复.
 * <p>
 * 只驱动 replaceAllWithCompensation (包级可见), 不碰 STOP/START 的 ssh 依赖 —
 * 用内存命令记录 transport, 断言命令序列而非真机文件系统 (禁连真机红线).
 *
 * @author Yanglf
 */
class RestartRowExecutorTest {

    private static final String DEPLOY = "/data/app";
    private static final String LIB = DEPLOY + "/lib";
    private static final String OLD_JAR = "app-1.0.jar";
    private static final String NEW_JAR = "app-2.0.jar";
    private static final String NEW_FILE = "brand-new.jar";
    /** 备份根内旧文件落点 (BACKUP 步的 bakPath) */
    private static final String BAK_ROOT = DEPLOY + "/.stoneplus-rel-bak/i1";
    private static final String BAK_OLD = BAK_ROOT + "/" + OLD_JAR;

    private RestartRowExecutor executor;
    private RemoteFileTransport transport;
    private final List<String> commands = new ArrayList<>();
    /** 让指定的 mv 命令失败 (模拟第 N 个文件落位失败) */
    private String failMvContaining;

    @BeforeEach
    void setUp() throws Exception {
        transport = mock(RemoteFileTransport.class);
        RemoteFileTransportFactory factory = mock(RemoteFileTransportFactory.class);
        when(factory.open(any())).thenReturn(transport);
        when(transport.exec(anyString(), any())).thenAnswer(inv -> {
            String cmd = inv.getArgument(0, String.class);
            commands.add(cmd);
            if (cmd.startsWith("mv -f") && failMvContaining != null && cmd.contains(failMvContaining)) {
                return new RemoteFileTransport.ExecResult(1, "", "simulated mv failure", false);
            }
            return new RemoteFileTransport.ExecResult(0, "", "", false);
        });

        executor = new RestartRowExecutor(
                mock(ReleaseItemMapper.class), factory, mock(ReleaseTaskMapper.class),
                mock(ReleaseSshConnector.class), mock(HostMapper.class), mock(HostAccountMapper.class),
                new io.github.alablan.stoneplus.release.service.ProcessRestartSteps(
                        mock(ProcessHealthChecker.class), mock(ProcessPatternMatcher.class),
                        mock(IProcessManagedService.class), new StonePlusProperties()),
                new StonePlusProperties());
    }

    /** resolved_json = 分发段产物: FileResolved 列表 (手写 JSON, 不依赖 record 序列化) */
    private ReleaseItem item() {
        ReleaseItem item = new ReleaseItem();
        item.setId("i1");
        item.setReleaseId("r1");
        item.setDeployPath(DEPLOY);
        item.setStatus(ReleaseItemStatus.RUNNING);
        item.setResolvedJson("""
                {"files":[
                  {"artifactFile":"app-2.0.jar","targetDir":"lib",
                   "willBackupNames":["app-1.0.jar"],"isNewFile":false},
                  {"artifactFile":"brand-new.jar","targetDir":"lib",
                   "willBackupNames":[],"isNewFile":true}
                ]}
                """);
        item.setBackupManifestJson(JsonUtils.toJson(List.of(
                new ReleaseSnapshots.FileEntry(LIB + "/" + OLD_JAR, OLD_JAR, 100L, -1L, BAK_OLD, null))));
        return item;
    }

    private ReleaseCommandLog logs() {
        return new ReleaseCommandLog();
    }

    private void stubSecondMvFails() throws Exception {
        failMvContaining = null;
        int[] mvCount = new int[1];
        when(transport.exec(anyString(), any())).thenAnswer(inv -> {
            String cmd = inv.getArgument(0, String.class);
            commands.add(cmd);
            if (cmd.startsWith("mv -f") && ++mvCount[0] == 2) {
                return new RemoteFileTransport.ExecResult(1, "", "simulated", false);
            }
            return new RemoteFileTransport.ExecResult(0, "", "", false);
        });
    }

    @Test
    void I12_版本改名落位失败_删新名并按旧名恢复_零命中新增只删() {
        // 第 2 个文件 (零命中新增) 落位失败 → 第 1 个 (版本改名) 已落位需补偿
        failMvContaining = NEW_FILE;

        ReleaseItem item = item();
        assertThatThrownBy(() -> executor.replaceAllWithCompensation(
                item, List.of(), BAK_ROOT, transport,
                System.currentTimeMillis() + 60_000L, logs()))
                .isInstanceOf(ReleaseRowSignals.RowFail.class)
                .hasMessageContaining("I12 补偿完成");

        // ① 删除已落位的新名文件 (版本改名场景的核心修复点)
        assertThat(commands).anyMatch(c -> c.equals("rm -f -- 'lib/" + NEW_JAR + "'"));
        // ② 按命中旧名从备份恢复到原名 (不是按新名 app-2.0.jar 找备份)
        assertThat(commands).anyMatch(c -> c.equals(
                "cp -p -- '" + BAK_OLD + "' 'lib/" + OLD_JAR + "'"));
        // ③ 不残留"把新名 cp 回去"的错误补偿
        assertThat(commands).noneMatch(c -> c.startsWith("cp -p") && c.contains(NEW_JAR));
        // ④ 补偿后不写误导性的 after_snapshot (FAILED 行交给下次 RESOLVE 重探)
        assertThat(item.getAfterSnapshotJson()).isNull();
    }

    @Test
    void I12_零命中新增中途失败_删除已落位新增不留基线() throws Exception {
        // 两个零命中新增文件, 第二个 mv 失败 → 第一个已落位需删除
        stubSecondMvFails();
        ReleaseItem onlyNew = item();
        onlyNew.setResolvedJson("""
                {"files":[
                  {"artifactFile":"first-new.jar","targetDir":"lib",
                   "willBackupNames":[],"isNewFile":true},
                  {"artifactFile":"second-new.jar","targetDir":"lib",
                   "willBackupNames":[],"isNewFile":true}
                ]}
                """);

        assertThatThrownBy(() -> executor.replaceAllWithCompensation(
                onlyNew, List.of(), BAK_ROOT, transport,
                System.currentTimeMillis() + 60_000L, logs()))
                .isInstanceOf(ReleaseRowSignals.RowFail.class);

        // 零命中新增没有旧文件可恢复 → 只删新名, 不产生 cp 恢复命令
        assertThat(commands).anyMatch(c -> c.equals("rm -f -- 'lib/first-new.jar'"));
        assertThat(commands).noneMatch(c -> c.startsWith("cp -p"));
    }

    @Test
    void REPLACE_命令序列不再mkdir_p_targetDir() throws Exception {
        // D3: 落位目录不存在 = 路径写错, RESOLVE 已在创建/分发时阻断 —
        // 执行期不再 mkdir 兜底掩盖问题 (成功路径全序列断言)
        ReleaseItem item = item();
        executor.replaceAllWithCompensation(item, List.of(), BAK_ROOT, transport,
                System.currentTimeMillis() + 60_000L, logs());

        assertThat(item.getAfterSnapshotJson()).isNotNull();   // 全量成功
        assertThat(commands).noneMatch(c -> c.startsWith("mkdir -p -- '" + LIB + "'"));
        // rm 命中旧文件 + mv 原子落位的既有序列保持
        assertThat(commands).anyMatch(c -> c.equals("rm -f -- 'lib/" + OLD_JAR + "'"));
        assertThat(commands).anyMatch(c -> c.startsWith("mv -f --") && c.contains(NEW_JAR));
    }

    @Test
    void REPLACE_目录消失mv失败_如实REPLACE_FAILED不掩盖() {
        // 执行期目录消失 → mv 失败 → 行内补偿 (删已落位文件) + RowFail, 不再靠 mkdir 掩盖
        failMvContaining = NEW_JAR;

        ReleaseItem item = item();
        assertThatThrownBy(() -> executor.replaceAllWithCompensation(
                item, List.of(), BAK_ROOT, transport,
                System.currentTimeMillis() + 60_000L, logs()))
                .isInstanceOf(ReleaseRowSignals.RowFail.class)
                .hasMessageContaining("simulated mv failure");
        assertThat(commands).noneMatch(c -> c.startsWith("mkdir"));
    }
}
