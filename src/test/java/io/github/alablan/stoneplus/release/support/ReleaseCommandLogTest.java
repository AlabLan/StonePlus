package io.github.alablan.stoneplus.release.support;

import io.github.alablan.stoneplus.common.util.JsonUtils;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link ReleaseCommandLog} 单测 — 续写模型 (v2 两阶段: 重启段续写分发段,
 * 行终态一次写回 = 两段完整历史同时保留) + 脱敏/尾部截断既有语义不漂移.
 *
 * @author Yanglf
 */
class ReleaseCommandLogTest {

    @Test
    void continuingFrom_nullOrBlank_givesEmptyCollector() {
        assertThat(ReleaseCommandLog.continuingFrom(null).toJson()).isNull();
        assertThat(ReleaseCommandLog.continuingFrom("").toJson()).isNull();
        assertThat(ReleaseCommandLog.continuingFrom("  ").toJson()).isNull();
    }

    @Test
    void continuingFrom_corruptJson_degradesToEmpty() {
        ReleaseCommandLog log = ReleaseCommandLog.continuingFrom("{not-json");
        log.add("STOP", "systemctl stop app", 0, "", "", 12, ReleaseCommandLog.SOURCE_PLATFORM);
        // 前段损坏不阻塞本段 — 只记本段一条
        List<ReleaseCommandLog.Entry> entries = parse(log.toJson());
        assertThat(entries).hasSize(1);
        assertThat(entries.get(0).stage()).isEqualTo("STOP");
    }

    @Test
    void continuingFrom_appendsAfterExistingEntries_twoSegmentsPreserved() {
        // 分发段: 一段 RESOLVE + 一段 TRANSFER
        ReleaseCommandLog dist = new ReleaseCommandLog();
        dist.add("RESOLVE", "stat lib", 0, "", "", 5, ReleaseCommandLog.SOURCE_PLATFORM);
        dist.add("TRANSFER", "sha256sum app.jar", 0, "abc  app.jar", "", 88,
                ReleaseCommandLog.SOURCE_PLATFORM);
        String distJson = dist.toJson();

        // 重启段: 从分发段 JSON 续写, 追加 STOP/BACKUP
        ReleaseCommandLog restart = ReleaseCommandLog.continuingFrom(distJson);
        restart.add("STOP", "systemctl stop app", 0, "", "", 900, ReleaseCommandLog.SOURCE_PLATFORM);
        restart.add("BACKUP", "cp -p app.jar /bak", 0, "", "", 30, ReleaseCommandLog.SOURCE_PLATFORM);
        List<ReleaseCommandLog.Entry> entries = parse(restart.toJson());

        // 两段同时保留, 顺序 = 分发段在前
        assertThat(entries).extracting(ReleaseCommandLog.Entry::stage)
                .containsExactly("RESOLVE", "TRANSFER", "STOP", "BACKUP");
        // 既有 USER 脱敏结果原样保留 (不二次脱敏): 手动构造一条已掩码的 USER 记录
        ReleaseCommandLog userSeg = new ReleaseCommandLog();
        userSeg.add("START", "start.sh --password=******", 0, "", "", 3,
                ReleaseCommandLog.SOURCE_USER);
        ReleaseCommandLog next = ReleaseCommandLog.continuingFrom(userSeg.toJson());
        next.add("VERIFY", "probe", 0, "ALIVE", "", 7, ReleaseCommandLog.SOURCE_PLATFORM);
        List<ReleaseCommandLog.Entry> all = parse(next.toJson());
        assertThat(all.get(0).command()).isEqualTo("start.sh --password=******");
        assertThat(all.get(0).source()).isEqualTo("USER");
        assertThat(all).hasSize(2);
    }

    private static List<ReleaseCommandLog.Entry> parse(String json) {
        return JsonUtils.fromJson(json, new com.fasterxml.jackson.core.type.TypeReference<>() {
        });
    }
}
