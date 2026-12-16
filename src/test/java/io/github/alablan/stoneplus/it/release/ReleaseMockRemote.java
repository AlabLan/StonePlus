package io.github.alablan.stoneplus.it.release;

import io.github.alablan.stoneplus.file.transport.RemoteFileTransport;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransportFactory;
import io.github.alablan.stoneplus.release.service.ReleaseSshConnector;
import io.github.alablan.stoneplus.release.support.ReleasePaths;
import io.github.alablan.stoneplus.ssh.core.CommandRecord;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.LoggingSshConnection;
import io.github.alablan.stoneplus.ssh.core.SshConnection;
import org.apache.sshd.sftp.client.SftpClient;
import org.apache.sshd.sftp.common.SftpConstants;
import org.apache.sshd.sftp.common.SftpException;
import org.mockito.Mockito;

import java.io.ByteArrayOutputStream;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;

/**
 * 发版 IT 的假远端 (mock transportFactory + ReleaseSshConnector, 禁连真机 — 仓库硬规则).
 * <p>
 * transport 侧 = 内存假远端文件系统 (目录清单 + 文件内容 + 真实 sha256), cp/mv/rm/tar
 * 命令真实改状态, 回滚「文件内容还原」是状态断言; ssh 侧 = 逐身份 mock
 * {@link LoggingSshConnection}, kill -0 按「进程是否已被启动/停止」路由, ps 匹配在
 * exec_start (setsid) 后返回唯一候选 → MATCH_ACTIVE 自动绑定。
 * <p>
 * 路由设计对应真实生命周期: 初始 kill -0 = DEAD (ALREADY_DEAD 快速通过) →
 * exec_start 后 ALIVE (VERIFY 探活通过) → kill -TERM/-KILL 后 DEAD (回滚单的 STOP 通过)。
 * /proc 启动时间 (NOW/ETIMES) 返回恒定值 — 启动绑定的 processStartTime 与探活身份比对同源。
 *
 * @author Yanglf
 */
final class ReleaseMockRemote {

    static final long START_EPOCH = 1_700_000_000L;
    private static final String USER = "appuser";
    private static final long CANDIDATE_PID = 8888L;
    private static final Pattern QUOTED = Pattern.compile("'([^']*)'");

    /** 并发安全: 逐行并行执行会同时路由 exec/write — 内层目录用并发 Map */
    final Map<String, java.util.concurrent.ConcurrentMap<String, byte[]>> remoteDirs =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** 测试钩子: 置位后下一次 setsid 启动命令不置 started (模拟「启动命令已执行但进程没起来」) */
    final java.util.concurrent.atomic.AtomicBoolean suppressNextStart =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    // 探测/执行是并发的 (逐行投线程池) — 逐身份缓存必须并发安全 (computeIfAbsent 建连)
    private final Map<HostIdentity, RemoteFileTransport> transports = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<HostIdentity, LoggingSshConnection> sshConns = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<HostIdentity, Boolean> started = new java.util.concurrent.ConcurrentHashMap<>();
    private final RemoteFileTransportFactory transportFactory;
    private final ReleaseSshConnector sshConnector;

    ReleaseMockRemote(RemoteFileTransportFactory transportFactory, ReleaseSshConnector sshConnector) {
        this.transportFactory = transportFactory;
        this.sshConnector = sshConnector;
    }

    /** 每用例前重置状态 (factory/connector 桩在构造时已挂, 不重挂) */
    void reset() {
        remoteDirs.clear();
        transports.clear();
        sshConns.clear();
        started.clear();
        Mockito.reset(transportFactory, sshConnector);
        Mockito.doAnswer(inv -> transportFor(inv.getArgument(0, HostIdentity.class)))
                .when(transportFactory).open(any());
        Mockito.doAnswer(inv -> sshFor(inv.getArgument(0, HostIdentity.class)))
                .when(sshConnector).connect(any());
    }

    // ============== 假远端数据操作 ==============

    void putFile(String dir, String name, byte[] content) {
        remoteDirs.computeIfAbsent(dir, k -> new java.util.concurrent.ConcurrentHashMap<>()).put(name, content);
    }

    byte[] file(String dir, String name) {
        java.util.concurrent.ConcurrentMap<String, byte[]> d = remoteDirs.get(dir);
        return d == null ? null : d.get(name);
    }

    /** 平台临时文件计数 (分发红线断言: 分发只落 tmp 不动目标文件) */
    int tmpCount(String dir) {
        java.util.concurrent.ConcurrentMap<String, byte[]> d = remoteDirs.get(dir);
        if (d == null) {
            return 0;
        }
        return (int) d.keySet().stream().filter(k -> k.contains(".stoneplus-rel-tmp.")).count();
    }

    // ============== transport 侧 ==============

    private RemoteFileTransport transportFor(HostIdentity identity) {
        return transports.computeIfAbsent(identity, id -> {
            RemoteFileTransport t = Mockito.mock(RemoteFileTransport.class);
            stubTransportFs(t);
            return t;
        });
    }

    private void stubTransportFs(RemoteFileTransport transport) {
        try {
            Mockito.doAnswer(inv -> {
                String path = inv.getArgument(0);
                if (!remoteExists(path)) {
                    throw new SftpException(SftpConstants.SSH_FX_NO_SUCH_FILE, "no such file");
                }
                byte[] content = remoteFile(path);
                SftpClient.Attributes attrs = new SftpClient.Attributes();
                if (content == null) {
                    attrs.perms(0040000 | 0755);   // 目录
                } else {
                    attrs.perms(0100000 | 0644);
                    attrs.size(content.length);
                }
                return attrs;
            }).when(transport).stat(anyString());
            Mockito.doAnswer(inv -> {
                String path = inv.getArgument(0);
                java.util.concurrent.ConcurrentMap<String, byte[]> dir = remoteDirs.get(path);
                if (dir == null) {
                    throw new SftpException(SftpConstants.SSH_FX_NO_SUCH_FILE, "no such file");
                }
                List<SftpClient.DirEntry> out = new ArrayList<>();
                for (Map.Entry<String, byte[]> e : dir.entrySet()) {
                    if (e.getKey().endsWith("/")) {
                        SftpClient.Attributes attrs = new SftpClient.Attributes();
                        attrs.perms(0040000 | 0755);
                        out.add(new SftpClient.DirEntry(e.getKey().substring(0, e.getKey().length() - 1),
                                e.getKey(), attrs));
                    } else {
                        out.add(entry(e.getKey(), e.getValue()));
                    }
                }
                return out;
            }).when(transport).readDir(anyString());
            Mockito.when(transport.exec(anyString(), any()))
                    .thenAnswer(inv -> transportRoute(inv.getArgument(0, String.class)));
            // write: 捕获写入内容, close 时落到假远端 (tmp 注册)
            Mockito.doAnswer(inv -> {
                String path = inv.getArgument(0);
                return new ByteArrayOutputStream() {
                    @Override
                    public void close() throws java.io.IOException {
                        super.close();
                        putFile(ReleasePaths.parentOf(path), ReleasePaths.nameOf(path), toByteArray());
                    }
                };
            }).when(transport).write(anyString(), anyInt(), any());
        } catch (java.io.IOException e) {
            throw new IllegalStateException("transport 桩失败", e);   // 仅满足受检签名, 桩不会真调
        }
    }

    private boolean remoteExists(String path) {
        if (remoteDirs.containsKey(path)) {
            return true;
        }
        return remoteFile(path) != null;
    }

    private byte[] remoteFile(String path) {
        java.util.concurrent.ConcurrentMap<String, byte[]> dir = remoteDirs.get(ReleasePaths.parentOf(path));
        return dir == null ? null : dir.get(ReleasePaths.nameOf(path));
    }

    private void putRemoteFile(String path, byte[] content) {
        putFile(ReleasePaths.parentOf(path), ReleasePaths.nameOf(path), content);
    }

    /** transport exec 路由 — 命令真实改内存假远端状态 (镜像 ReleaseRowExecutorTest 假远端) */
    private RemoteFileTransport.ExecResult transportRoute(String cmd) {
        List<String> a = args(cmd);
        if (cmd.startsWith("df -kP")) {
            return new RemoteFileTransport.ExecResult(0,
                    "Filesystem 1024-blocks Used Available Capacity Mounted on\n"
                            + "/dev/sda1 104857600 1000 104856600 1% /data\n", "", false);
        }
        if (cmd.startsWith("sha256sum")) {
            byte[] content = a.isEmpty() ? null : remoteFile(a.get(0));
            if (content == null) {
                return new RemoteFileTransport.ExecResult(1, "",
                        "sha256sum: " + a + ": No such file or directory", false);
            }
            return new RemoteFileTransport.ExecResult(0, sha256Hex(content) + "  " + a.get(0) + "\n", "", false);
        }
        if (cmd.startsWith("mkdir -p")) {
            for (String dir : a) {
                remoteDirs.computeIfAbsent(dir, k -> new java.util.concurrent.ConcurrentHashMap<>());
            }
            return new RemoteFileTransport.ExecResult(0, "", "", false);
        }
        if (cmd.startsWith("cp -p")) {
            byte[] src = remoteFile(a.get(0));
            if (src == null) {
                return new RemoteFileTransport.ExecResult(1, "", "cp: cannot stat", false);
            }
            putRemoteFile(a.get(1), src);
            return new RemoteFileTransport.ExecResult(0, "", "", false);
        }
        if (cmd.startsWith("tar -xf")) {
            return new RemoteFileTransport.ExecResult(0, "", "", false);   // REPLACE_FILE 场景不解包
        }
        if (cmd.startsWith("cp -a")) {
            return new RemoteFileTransport.ExecResult(0, "", "", false);
        }
        if (cmd.startsWith("mv -f") || cmd.startsWith("mv --")) {
            String srcPath = a.get(0);
            String dstPath = a.get(1);
            if (remoteDirs.containsKey(srcPath)) {
                remoteDirs.put(dstPath, remoteDirs.remove(srcPath));
                return new RemoteFileTransport.ExecResult(0, "", "", false);
            }
            byte[] src = remoteFile(srcPath);
            if (src == null) {
                return new RemoteFileTransport.ExecResult(1, "", "mv: cannot stat", false);
            }
            if (remoteDirs.containsKey(dstPath)) {
                return new RemoteFileTransport.ExecResult(1, "", "mv: target exists", false);
            }
            remoteDirs.get(ReleasePaths.parentOf(srcPath)).remove(ReleasePaths.nameOf(srcPath));
            putRemoteFile(dstPath, src);
            return new RemoteFileTransport.ExecResult(0, "", "", false);
        }
        if (cmd.startsWith("rm -rf") || cmd.startsWith("rm -f")) {
            for (String path : a) {
                boolean recursive = cmd.startsWith("rm -rf");
                remoteDirs.keySet().removeIf(k -> k.equals(path) || (recursive && k.startsWith(path + "/")));
                java.util.concurrent.ConcurrentMap<String, byte[]> parent = remoteDirs.get(ReleasePaths.parentOf(path));
                if (parent != null) {
                    parent.remove(ReleasePaths.nameOf(path));
                }
            }
            return new RemoteFileTransport.ExecResult(0, "", "", false);
        }
        if (cmd.startsWith("find")) {
            String root = a.get(0);
            List<String> files = new ArrayList<>();
            for (Map.Entry<String, java.util.concurrent.ConcurrentMap<String, byte[]>> e : remoteDirs.entrySet()) {
                String dir = e.getKey();
                if (dir.equals(root) || dir.startsWith(root + "/")) {
                    for (String name : e.getValue().keySet()) {
                        if (!name.endsWith("/")) {
                            files.add(dir + "/" + name);
                        }
                    }
                }
            }
            return new RemoteFileTransport.ExecResult(0, String.join("\n", files) + "\n", "", false);
        }
        return new RemoteFileTransport.ExecResult(0, "", "", false);
    }

    // ============== ssh 侧 (启停探活) ==============

    private LoggingSshConnection sshFor(HostIdentity identity) {
        return sshConns.computeIfAbsent(identity, id -> {
            LoggingSshConnection conn = Mockito.mock(LoggingSshConnection.class);
            // 命令记录真实累积 (镜像 LoggingSshConnection 行为): 行执行器 drainSshRecords
            // 才能汇入 command_log — 2026-11-26 之前恒返回空表, 命令日志列永远是 null
            List<CommandRecord> records = java.util.Collections.synchronizedList(new ArrayList<>());
            Mockito.doAnswer(inv -> {
                String cmd = inv.getArgument(0);
                long startMs = System.currentTimeMillis();
                SshConnection.CommandResult r = sshRoute(id, cmd);
                records.add(new CommandRecord(records.size() + 1, cmd, r.exitCode(),
                        r.stdout(), r.stderr(), System.currentTimeMillis() - startMs, null));
                return r;
            }).when(conn).exec(anyString(), any(), org.mockito.ArgumentMatchers.anyLong());
            Mockito.when(conn.drainRecords()).thenReturn(records);
            return conn;
        });
    }

    /**
     * ssh exec 路由 (按真实生命周期建模):
     * kill -0 → 按进程启停状态; 信号命令 → 进程死; /proc 启动时间 → 恒定值;
     * ps 匹配 → exec_start (setsid) 前零候选 / 后唯一候选; 其余成功。
     */
    private SshConnection.CommandResult sshRoute(HostIdentity identity, String cmd) {
        if (cmd.contains("kill -0")) {
            String marker = started.getOrDefault(identity, Boolean.FALSE) ? "ALIVE" : "DEAD";
            return new SshConnection.CommandResult(0, marker + "\n", "", 1);
        }
        if (cmd.contains("kill -TERM") || cmd.contains("kill -KILL")) {
            started.put(identity, Boolean.FALSE);   // 信号命令真实杀死假进程
            return new SshConnection.CommandResult(0, "ok\n", "", 1);
        }
        if (cmd.startsWith("echo \"NOW=")) {
            return new SshConnection.CommandResult(0,
                    "NOW=" + (START_EPOCH + 1000) + " ETIMES=1000\n", "", 1);
        }
        if (cmd.contains("setsid")) {
            if (suppressNextStart.compareAndSet(true, false)) {
                // 模拟启动失败: 命令已执行但假进程未起跑 (ps 零候选 → START_NO_MATCH_TIMEOUT)
                return new SshConnection.CommandResult(0, "ok\n", "", 1);
            }
            started.put(identity, Boolean.TRUE);   // exec_start 已下发 → 假进程起跑
            return new SshConnection.CommandResult(0, "ok\n", "", 1);
        }
        if (cmd.contains("ps -eww")) {
            String marker = "---STONE_PLUS_DONE---";
            if (!started.getOrDefault(identity, Boolean.FALSE)) {
                return new SshConnection.CommandResult(0, marker + "\n", "", 1);
            }
            return new SshConnection.CommandResult(0, marker + "\n"
                    + CANDIDATE_PID + " 1 " + USER + " /app"
                    + " Thu Mar 27 16:11:56 2025 01:23 java -jar app.jar\n", "", 1);
        }
        if (cmd.contains("ps -o stat=")) {
            return new SshConnection.CommandResult(0, "S\n", "", 1);   // 非僵尸
        }
        if (cmd.contains("ps -o user=")) {
            return new SshConnection.CommandResult(0, USER + "\n", "", 1);
        }
        return new SshConnection.CommandResult(0, "ok\n", "", 1);
    }

    // ============== 小工具 ==============

    private static List<String> args(String cmd) {
        List<String> out = new ArrayList<>();
        Matcher m = QUOTED.matcher(cmd);
        while (m.find()) {
            out.add(m.group(1));
        }
        return out;
    }

    static SftpClient.DirEntry entry(String name, byte[] content) {
        SftpClient.Attributes attrs = new SftpClient.Attributes();
        attrs.perms(0100000 | 0644);
        attrs.size(content == null ? 0 : content.length);
        attrs.modifyTime(FileTime.from(Instant.ofEpochSecond(1730000000L)));
        return new SftpClient.DirEntry(name, name, attrs);
    }

    static String sha256Hex(byte[] content) {
        return HexFormat.of().formatHex(sha256(content));
    }

    static byte[] sha256(byte[] content) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(content);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
