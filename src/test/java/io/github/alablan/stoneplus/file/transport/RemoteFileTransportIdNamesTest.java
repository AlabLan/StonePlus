package io.github.alablan.stoneplus.file.transport;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link RemoteFileTransport#parseGetentMaps(String)} /
 * {@link RemoteFileTransport#parseIdMaps(String)} 解析契约 —
 * SFTP v3 (OpenSSH) readdir 只有数字 uid/gid, 属主/组名靠一次 getent (NSS 感知,
 * 2026-10-28 起主路径) / awk 读文件 (回退) 映射; 这里锁住输出格式解析与畸形行容错.
 */
class RemoteFileTransportIdNamesTest {

    @Test
    void parsesPasswdAndGroupSections() {
        String stdout = """
                0\troot
                1000\tdeploy
                33\twww-data
                STONEPLUS_ID_SEP
                0\troot
                33\twww-data
                1000\tdeploy
                """;
        RemoteFileTransport.IdNames r = RemoteFileTransport.parseIdMaps(stdout);
        assertThat(r.users()).containsEntry(0, "root").containsEntry(1000, "deploy").containsEntry(33, "www-data");
        assertThat(r.groups()).containsEntry(0, "root").containsEntry(33, "www-data").containsEntry(1000, "deploy");
    }

    @Test
    void skipsMalformedLines() {
        // 非数字 id / 空 tab / 空名字 / 空行 — 全部跳过, 不抛异常
        String stdout = """
                root:x:0:0:root:/root:/bin/bash

                not-a-number\tghost
                1001\t
                1002\tsvc
                STONEPLUS_ID_SEP
                bad-group-line
                1002\tsvcgrp
                """;
        RemoteFileTransport.IdNames r = RemoteFileTransport.parseIdMaps(stdout);
        assertThat(r.users()).containsOnlyKeys(1002);
        assertThat(r.users()).containsEntry(1002, "svc");
        assertThat(r.groups()).containsOnlyKeys(1002);
    }

    @Test
    void duplicateIdsKeepFirstOccurrence() {
        String stdout = "1000\tfirst\n1000\tsecond\nSTONEPLUS_ID_SEP\n";
        RemoteFileTransport.IdNames r = RemoteFileTransport.parseIdMaps(stdout);
        assertThat(r.users()).containsEntry(1000, "first");
    }

    @Test
    void emptyStdoutYieldsEmptyMaps() {
        RemoteFileTransport.IdNames r = RemoteFileTransport.parseIdMaps("");
        assertThat(r.users()).isEmpty();
        assertThat(r.groups()).isEmpty();
    }

    @Test
    void groupSectionOnlyParsesAfterSeparator() {
        // 分隔符前的行全算 passwd 段 — group 名不会串进 users
        String stdout = "0\troot\nSTONEPLUS_ID_SEP\n33\twww-data\n";
        RemoteFileTransport.IdNames r = RemoteFileTransport.parseIdMaps(stdout);
        assertThat(r.users()).containsOnlyKeys(0);
        assertThat(r.groups()).containsOnlyKeys(33);
    }

    // ============== getent 主路径 (2026-10-28) ==============

    @Test
    void parsesGetentPasswdAndGroupSections() {
        // 真实输出形态: getent passwd 5304 → someuser:x:5304:4210:...
        String stdout = """
                root:x:0:0:root:/root:/bin/bash
                someuser:x:5304:4210:someuser:/home/someuser:/bin/bash
                STONEPLUS_ID_SEP
                root:x:0:
                ops:x:4210:someuser,other
                """;
        RemoteFileTransport.IdNames r = RemoteFileTransport.parseGetentMaps(stdout);
        assertThat(r.users()).containsEntry(0, "root").containsEntry(5304, "someuser");
        assertThat(r.groups()).containsEntry(0, "root").containsEntry(4210, "ops");
    }

    @Test
    void getentGecosWithColonsDoesNotShiftUid() {
        // gecos 段含冒号只影响其后字段 — 前 3 段 (name/x/uid) 定长
        String stdout = "svc:x:1001:1001:svc:comment:with:colons:/home/svc:/bin/sh\n";
        RemoteFileTransport.IdNames r = RemoteFileTransport.parseGetentMaps(stdout);
        assertThat(r.users()).containsEntry(1001, "svc");
    }

    @Test
    void getentSkipsMalformedLines() {
        String stdout = """
                not-a-passwd-line
                bad:x:abc:100:x
                :x:5:5:x

                STONEPLUS_ID_SEP
                short:x:9
                good:x:42:42:x
                """;
        RemoteFileTransport.IdNames r = RemoteFileTransport.parseGetentMaps(stdout);
        assertThat(r.users()).isEmpty();
        assertThat(r.groups()).containsEntry(42, "good");
    }

    @Test
    void getentDuplicateIdsKeepFirstOccurrence() {
        String stdout = "a:x:1000:1:x\nb:x:1000:1:x\n";
        RemoteFileTransport.IdNames r = RemoteFileTransport.parseGetentMaps(stdout);
        assertThat(r.users()).containsEntry(1000, "a");
    }

    @Test
    void getentCommandCoversBothSides() {
        // Set 无序 — 断言只锁结构, 不锁 id 顺序
        String cmd = RemoteFileTransport.getentCommand(java.util.Set.of(5304, 0), java.util.Set.of(4210));
        assertThat(cmd).startsWith("getent passwd ")
                .contains("5304").contains("0")
                .contains("; echo STONEPLUS_ID_SEP; getent group 4210");
    }

    @Test
    void getentCommandGroupOnlyPrefixesSeparator() {
        // 只有 group 段时先打 SEP — 解析侧才能把行归入 groups 而不是 users
        String cmd = RemoteFileTransport.getentCommand(java.util.Set.of(), java.util.Set.of(4210));
        assertThat(cmd).isEqualTo("echo STONEPLUS_ID_SEP; getent group 4210");
    }

    @Test
    void getentCommandUsersOnlyHasNoSeparator() {
        String cmd = RemoteFileTransport.getentCommand(java.util.Set.of(5304), java.util.Set.of());
        assertThat(cmd).isEqualTo("getent passwd 5304");
    }
}
