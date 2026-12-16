package io.github.alablan.stoneplus.release.service;

import io.github.alablan.stoneplus.common.util.ShellQuote;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransport;
import io.github.alablan.stoneplus.release.enums.ReleaseErrorCategory;
import io.github.alablan.stoneplus.release.enums.ReleaseItemStage;
import io.github.alablan.stoneplus.release.entity.ReleaseItem;
import io.github.alablan.stoneplus.release.mapper.ReleaseItemMapper;
import io.github.alablan.stoneplus.release.support.ReleaseCommandLog;
import io.github.alablan.stoneplus.release.support.ReleaseTimeBudget;
import io.github.alablan.stoneplus.ssh.core.CommandRecord;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.LoggingSshConnection;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * 发版行执行器共用底座 (SPEC_RELEASE_ROLLBACK_V2 §7 拆分) — 分发执行器与
 * 重启执行器共享: 行写库 / 超时预算 / transport+ssh 双通道开关 / 命令日志 /
 * 清理与小工具. 自身不定义业务步骤.
 * <p>
 * 阶段全景 (v2): {@link StageTimeline} 在每阶段边界写 stage_states_json
 * (RUNNING 进 / SUCCESS·FAILED 出), 行终态汇总时不重复写.
 *
 * @author Yanglf
 */
@Slf4j
abstract class ReleaseRowSupport {

    static final int COPY_BUFFER_SIZE = 64 * 1024;
    /** 错误文案截断 (对齐 file-dist) */
    static final int MESSAGE_LIMIT = 1000;

    protected final ReleaseItemMapper itemMapper;
    protected final StonePlusProperties properties;

    protected ReleaseRowSupport(ReleaseItemMapper itemMapper, StonePlusProperties properties) {
        this.itemMapper = itemMapper;
        this.properties = properties;
    }

    // ============== 阶段全景 (stage_states_json) ==============

    /**
     * 行内阶段时间线 — 逐阶段 status/startedAt/finishedAt, 阶段边界落库
     * (v2 §2.3 阶段全景; 详情页胶囊链数据源). 单执行器内串行使用, 非线程安全.
     */
    static final class StageTimeline {
        private final java.util.Map<String, Entry> entries;
        private final String itemId;
        private final ReleaseItemMapper itemMapper;

        /**
         * initialJson: 前一段执行器已写好的阶段全景 (v2 两段衔接 — 重启段
         * 预载分发段的 RESOLVE/TRANSFER, 避免整列覆盖写抹掉前段).
         */
        StageTimeline(String itemId, ReleaseItemMapper itemMapper, String initialJson) {
            this.itemId = itemId;
            this.itemMapper = itemMapper;
            this.entries = new java.util.LinkedHashMap<>();
            if (initialJson != null && !initialJson.isBlank()
                    && !initialJson.startsWith("{}")) {
                try {
                    var raw = io.github.alablan.stoneplus.common.util.JsonUtils.fromJson(
                            initialJson, new com.fasterxml.jackson.core.type.TypeReference<
                                    java.util.Map<String, RawEntry>>() {
                            });
                    if (raw != null) {
                        for (var e : raw.entrySet()) {
                            entries.put(e.getKey(), new Entry(
                                    e.getValue().status, e.getValue().startedAt,
                                    e.getValue().finishedAt));
                        }
                    }
                } catch (Exception ignore) {
                    // 预载失败不阻塞执行 — 时间线退化为仅本段
                }
            }
        }

        /** 预载用 raw 形状 (与 Entry 同构) */
        record RawEntry(String status, String startedAt, String finishedAt) {
        }

        void enter(ReleaseItemStage stage) {
            entries.put(stage.name(), new Entry("RUNNING", Instant.now().toString(), null));
            flush();
        }

        void success(ReleaseItemStage stage) {
            Entry e = entries.get(stage.name());
            if (e != null) {
                e.status = "SUCCESS";
                e.finishedAt = Instant.now().toString();
            }
            flush();
        }

        void failed(ReleaseItemStage stage) {
            Entry e = entries.get(stage.name());
            if (e != null) {
                e.status = "FAILED";
                e.finishedAt = Instant.now().toString();
            } else {
                entries.put(stage.name(), new Entry("FAILED", Instant.now().toString(), Instant.now().toString()));
            }
            flush();
        }

        private void flush() {
            try {
                itemMapper.updateStageStates(itemId, io.github.alablan.stoneplus.common.util.JsonUtils.toJson(entries));
            } catch (Exception e) {
                log.warn("[release] stage_states_json 落库失败 (不影响执行): itemId={}, err={}",
                        itemId, e.toString());
            }
        }

        /** Jackson 序列化探针 (测试用; 与 Entry 同形) */
        record StageTimelineProbe(String status, String startedAt, String finishedAt) {
        }

        static final class Entry {
            /** Jackson 序列化走 public 字段 (无 getter) — 三字段必须 public */
            public String status;
            public String startedAt;
            public String finishedAt;

            Entry(String status, String startedAt, String finishedAt) {
                this.status = status;
                this.startedAt = startedAt;
                this.finishedAt = finishedAt;
            }
        }
    }

    // ============== 行写库 ==============

    void stage(ReleaseItem item, ReleaseItemStage stage) {
        item.setStage(stage);
        itemMapper.updateById(item);
    }

    void saveItem(ReleaseItem item) {
        itemMapper.updateById(item);
    }

    // ============== 超时预算 ==============

    /** 命令超时 = min(行剩余预算, 阶段专属预算), 下限 1s (FileDistRowExecutor 机制照抄) */
    static Duration remaining(long rowDeadline) {
        long ms = rowDeadline - System.currentTimeMillis();
        return Duration.ofMillis(Math.max(ms, 1000));
    }

    static Duration minOf(Duration a, Duration b) {
        return a.compareTo(b) <= 0 ? a : b;
    }

    void checkDeadline(long rowDeadline, ReleaseItemStage stage) {
        if (System.currentTimeMillis() > rowDeadline) {
            throw new ReleaseRowSignals.RowFail(stage, ReleaseErrorCategory.TIMEOUT,
                    "执行超时 (行级超时上限), 已停止");
        }
    }

    // ============== 通道开关 ==============

    RemoteFileTransport openTransport(HostIdentity identity, ReleaseItemStage failStage) {
        try {
            return transportFactory().open(identity);
        } catch (io.github.alablan.stoneplus.common.exception.BusinessException e) {
            boolean auth = e.getResultCode() == io.github.alablan.stoneplus.common.response.ResultCode.HOST_AUTH_FAILED;
            throw new ReleaseRowSignals.RowFail(failStage,
                    auth ? ReleaseErrorCategory.TARGET_AUTH : ReleaseErrorCategory.TARGET_CONNECT,
                    (auth ? "目标账号 " + identity.user() + "@" + identity.ip() + " 认证失败, 请检查账号密码"
                            : "目标主机 " + identity.ip() + " 连接失败, 请确认主机可达"));
        }
    }

    /** ssh 通道 (启停探活) — 建连 seam, 命令审计经 drainRecords 汇入收集器 */
    LoggingSshConnection openSsh(ReleaseSshConnector connector, HostIdentity identity,
                                 ReleaseItemStage failStage) {
        try {
            return connector.connect(identity);
        } catch (ReleaseRowSignals.RowFail e) {
            throw new ReleaseRowSignals.RowFail(failStage, e.category(), e.getMessage());
        }
    }

    protected abstract io.github.alablan.stoneplus.file.transport.RemoteFileTransportFactory transportFactory();

    /** LoggingSshConnection 记录汇入命令日志 (offset 追加 — drainRecords 不清空, 全量返回) */
    int drainSshRecords(LoggingSshConnection conn, int consumed, ReleaseItemStage stage,
                        ReleaseCommandLog logs) {
        List<CommandRecord> records = conn.drainRecords();
        for (int i = consumed; i < records.size(); i++) {
            CommandRecord r = records.get(i);
            logs.add(stage.name(), r.cmd(), r.exit(), r.stdout(), r.stderr(), r.ms(),
                    ReleaseCommandLog.SOURCE_PLATFORM);
        }
        return records.size();
    }    /** exec + 命令日志 + 非零退出抛 RowFail (镜像 file-dist execLogged) */
    void execLogged(RemoteFileTransport t, String command, Duration timeout,
                    ReleaseItemStage stage, ReleaseCommandLog logs, String source,
                    ReleaseErrorCategory failCategory) {
        RemoteFileTransport.ExecResult r;
        long startMs = System.currentTimeMillis();
        try {
            r = t.exec(command, timeout);
        } catch (IOException e) {
            logs.add(stage.name(), command, null, "", "命令通道异常: " + rootMessage(e), 0, source);
            throw new ReleaseRowSignals.RowFail(stage, failCategory, "命令执行通道异常: " + rootMessage(e));
        }
        logs.add(stage.name(), command, r.exitCode(), r.stdout(), r.stderr(),
                System.currentTimeMillis() - startMs, source);
        if (!r.exitOk()) {
            String reason = r.timedOut() ? "命令超时" : "退出码 " + r.exitCode();
            throw new ReleaseRowSignals.RowFail(stage, failCategory,
                    "命令执行失败 (" + reason + "): " + tailText(r, 400));
        }
    }

    // ============== 远端小工具 (双执行器共用) ==============

    boolean pathExistsQuietly(RemoteFileTransport t, String path) {
        try {
            t.stat(path);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    long statSizeQuietly(RemoteFileTransport t, String path) {
        try {
            return t.stat(path).getSize();
        } catch (Exception e) {
            return -1L;
        }
    }

    String remoteSha256Quietly(RemoteFileTransport t, String path, long sizeBytes,
                               ReleaseItemStage stage, ReleaseCommandLog logs, long rowDeadline) {
        String cmd = "sha256sum -- " + ShellQuote.quote(path);
        long startMs = System.currentTimeMillis();
        try {
            RemoteFileTransport.ExecResult r = t.exec(cmd, minOf(remaining(rowDeadline),
                    ReleaseTimeBudget.hashBudget(properties.getRelease(), properties.getProcess(), sizeBytes)));
            logs.add(stage.name(), cmd, r.exitCode(), r.stdout(), r.stderr(),
                    System.currentTimeMillis() - startMs, ReleaseCommandLog.SOURCE_PLATFORM);
            return parseSha256(r);
        } catch (IOException e) {
            logs.add(stage.name(), cmd, null, "", "探测异常: " + rootMessage(e), 0,
                    ReleaseCommandLog.SOURCE_PLATFORM);
            return null;
        }
    }

    void cleanupRemoteQuietly(RemoteFileTransport t, String path) {
        try {
            t.exec("rm -f -- " + ShellQuote.quote(path), properties.getFile().getProbeTimeout());
        } catch (Exception e) {
            log.warn("[release] 远端文件清理失败 (残留可按平台标记识别): {}", path);
        }
    }

    // ============== 小工具 ==============

    static String parseSha256Safely(RemoteFileTransport.ExecResult r) {
        if (r == null || !r.exitOk() || r.stdout() == null || r.stdout().isBlank()) {
            return null;
        }
        String first = r.stdout().trim().split("\\s+")[0];
        return first.length() == 64 && first.matches("[0-9a-fA-F]{64}") ? first : null;
    }

    private static String parseSha256(RemoteFileTransport.ExecResult r) {
        return parseSha256Safely(r);
    }

    static String shortHash(String hash) {
        return hash != null && hash.length() > 8 ? hash.substring(0, 8) + "…" : hash;
    }

    static String tailText(RemoteFileTransport.ExecResult r, int limit) {
        String out = (r.stderr() == null || r.stderr().isBlank()) ? r.stdout() : r.stderr();
        if (out == null || out.isBlank()) {
            return "(无输出)";
        }
        String trimmed = out.strip();
        return trimmed.length() > limit ? "..." + trimmed.substring(trimmed.length() - limit) : trimmed;
    }

    static String humanSize(long bytes) {
        if (bytes < 0) {
            return "未知";
        }
        if (bytes < 1024L * 1024) {
            return String.format("%.0fKB", bytes / 1024.0);
        }
        if (bytes < 1024L * 1024 * 1024) {
            return String.format("%.1fMB", bytes / 1024.0 / 1024.0);
        }
        return String.format("%.2fGB", bytes / 1024.0 / 1024.0 / 1024.0);
    }

    static String rootMessage(Throwable e) {
        return rootMessageOf(e);
    }

    /** 包内共享: 根因消息 (null/blank → 简单类名) */
    static String rootMessageOf(Throwable e) {
        String msg = e.getMessage();
        return msg == null || msg.isBlank() ? e.getClass().getSimpleName() : msg;
    }

    static String truncate(String s) {
        if (s == null || s.length() <= MESSAGE_LIMIT) {
            return s;
        }
        return s.substring(0, MESSAGE_LIMIT);
    }

    static java.security.MessageDigest newSha256() {
        try {
            return java.security.MessageDigest.getInstance("SHA-256");
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("JDK 缺少 SHA-256", e);
        }
    }

    static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit((b >> 0) & 0xF, 16));
        }
        return sb.toString();
    }

    static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }

    /** 平台临时本地读 (sha256 传输校验用) */
    static byte[] readLocalFile(String path) throws IOException {
        return Files.readAllBytes(Path.of(path));
    }
}
