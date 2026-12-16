package io.github.alablan.stoneplus.distribution.support;

import io.github.alablan.stoneplus.config.StonePlusProperties;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * FileDistTimeBudget 纯函数单测 — 锁定 max(基本值, 动态值) 语义与公式形状.
 * 数值均为手算锚点, 改公式必改这里.
 */
class FileDistTimeBudgetTest {

    private final StonePlusProperties properties = new StonePlusProperties();
    private final StonePlusProperties.FileDist cfg = properties.getFileDist();

    // ---- 行级 ----

    @Test
    void rowBudget_sizeNull_returnsFloor() {
        assertThat(FileDistTimeBudget.rowBudget(cfg, null)).isEqualTo(Duration.ofMinutes(30));
        assertThat(FileDistTimeBudget.rowBudget(cfg, 0L)).isEqualTo(Duration.ofMinutes(30));
    }

    @Test
    void rowBudget_smallFile_floorWins() {
        // 100MB @ 500KB/s = 200s ≈ 3.3min; +15min 基底 = 18.3min < 30min floor
        long size = 100L * 1024 * 1024;
        assertThat(FileDistTimeBudget.rowBudget(cfg, size)).isEqualTo(Duration.ofMinutes(30));
    }

    @Test
    void rowBudget_20GiB_dynamicWins() {
        // 20GiB @ 500KB/s = 41943s; + 15min = 42843s ≈ 11.9h
        long size = 20L * 1024 * 1024 * 1024;
        Duration expected = Duration.ofMinutes(15).plusSeconds(size / (500L * 1024));
        assertThat(FileDistTimeBudget.rowBudget(cfg, size)).isEqualTo(expected);
        assertThat(expected.toHours()).isEqualTo(11);
    }

    // ---- 打包 ----

    @Test
    void packBudget_smallDir_floorWins() {
        // 1GB @ 20MB/s = 51.2s < 10min floor; du 失败 (-1) 同样 floor
        assertThat(FileDistTimeBudget.packBudget(cfg, 1L * 1024 * 1024 * 1024))
                .isEqualTo(Duration.ofMinutes(10));
        assertThat(FileDistTimeBudget.packBudget(cfg, -1)).isEqualTo(Duration.ofMinutes(10));
    }

    @Test
    void packBudget_20GiB_dynamicWins() {
        long size = 20L * 1024 * 1024 * 1024;
        Duration expected = Duration.ofSeconds(size / (20L * 1024 * 1024));
        assertThat(FileDistTimeBudget.packBudget(cfg, size)).isEqualTo(expected);
        assertThat(expected.toMinutes()).isEqualTo(17);
    }

    // ---- md5 ----

    @Test
    void md5Budget_smallFile_probeTimeoutWins() {
        assertThat(FileDistTimeBudget.md5Budget(properties, 100L * 1024 * 1024))
                .isEqualTo(properties.getFile().getProbeTimeout());
    }

    @Test
    void md5Budget_20GiB_dynamicWins() {
        long size = 20L * 1024 * 1024 * 1024;
        Duration expected = Duration.ofSeconds(size / (50L * 1024 * 1024));
        assertThat(FileDistTimeBudget.md5Budget(properties, size)).isEqualTo(expected);
        assertThat(expected.toMinutes()).isEqualTo(6);
    }

    // ---- 任务级 ----

    @Test
    void taskBudget_smallTask_floorWins() {
        // 5 行 × 30min floor = 150min / 5 lanes × 1.5 = 45min < 4h (List.of 不收 null, 用 Arrays.asList)
        List<Long> sizes = java.util.Arrays.asList(
                100L * 1024 * 1024, null, 0L, 50L * 1024 * 1024, 10L * 1024 * 1024);
        assertThat(FileDistTimeBudget.taskBudget(cfg, sizes)).isEqualTo(Duration.ofHours(4));
    }

    @Test
    void taskBudget_fullLoad_dynamicWins() {
        // 100 行 20GiB: Σ = 100 × (15min + 41943s) / 20 lanes × 1.5
        long size = 20L * 1024 * 1024 * 1024;
        List<Long> sizes = List.copyOf(java.util.Collections.nCopies(100, size));
        Duration rowBudget = FileDistTimeBudget.rowBudget(cfg, size);
        Duration expected = Duration.ofMillis((long) (rowBudget.toMillis() * 100L / 20 * 1.5));
        assertThat(FileDistTimeBudget.taskBudget(cfg, sizes)).isEqualTo(expected);
        // 兜底量级 sanity: 远超 4h, 但收敛在 ~90h 量级而非无界
        assertThat(expected.toHours()).isBetween(80L, 100L);
    }

    @Test
    void taskBudget_lanesCappedByRowNotPool() {
        // 2 行 20GiB: lanes = min(20, 2) = 2, Σ/2×1.5 = rowBudget × 1.5
        long size = 20L * 1024 * 1024 * 1024;
        List<Long> sizes = List.of(size, size);
        Duration rowBudget = FileDistTimeBudget.rowBudget(cfg, size);
        Duration expected = Duration.ofMillis((long) (rowBudget.toMillis() * 1.5));
        assertThat(FileDistTimeBudget.taskBudget(cfg, sizes)).isEqualTo(expected);
    }

    @Test
    void taskBudget_emptyRows_floor() {
        assertThat(FileDistTimeBudget.taskBudget(cfg, List.of())).isEqualTo(Duration.ofHours(4));
    }
}
