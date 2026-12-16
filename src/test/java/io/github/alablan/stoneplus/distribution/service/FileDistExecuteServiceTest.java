package io.github.alablan.stoneplus.distribution.service;

import io.github.alablan.stoneplus.distribution.enums.FileDistTaskStatus;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 任务终态判定 (SPEC_FILE_DISTRIBUTION §1.3 汇总语义).
 *
 * @author Yanglf
 */
class FileDistExecuteServiceTest {

    @Test
    void 取消优先_哪怕部分行已成功() {
        assertThat(FileDistExecuteService.deriveFinalStatus(true, 5, 0, 0))
                .isEqualTo(FileDistTaskStatus.CANCELLED);
    }

    @Test
    void 全成功含全跳过_SUCCESS() {
        assertThat(FileDistExecuteService.deriveFinalStatus(false, 10, 0, 0))
                .isEqualTo(FileDistTaskStatus.SUCCESS);
        assertThat(FileDistExecuteService.deriveFinalStatus(false, 0, 0, 10))
                .isEqualTo(FileDistTaskStatus.SUCCESS);
    }

    @Test
    void 全失败且无成功无跳过_FAILED() {
        assertThat(FileDistExecuteService.deriveFinalStatus(false, 0, 10, 0))
                .isEqualTo(FileDistTaskStatus.FAILED);
    }

    @Test
    void 混合结果_PARTIAL() {
        assertThat(FileDistExecuteService.deriveFinalStatus(false, 7, 2, 1))
                .isEqualTo(FileDistTaskStatus.PARTIAL);
        assertThat(FileDistExecuteService.deriveFinalStatus(false, 0, 1, 9))
                .isEqualTo(FileDistTaskStatus.PARTIAL);
    }
}
