package io.github.alablan.stoneplus.host.dto.account;

import io.github.alablan.stoneplus.host.entity.CheckResult;
import io.github.alablan.stoneplus.host.entity.CheckType;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link AccountCheckLogVO} 单元测试。
 * <p>
 * {@code category} 字段契约:
 * <ul>
 *   <li>SUCCESS log → category = null (语义: 无分类)</li>
 *   <li>FAILED log → category = 具体枚举 (例 AUTH_FAIL)</li>
 * </ul>
 *
 * @author Yanglf
 */
class AccountCheckLogVOTest {

    @Test
    @DisplayName("build success log: category 必须为 null (无分类语义)")
    void build_successLog_categoryIsNull() {
        AccountCheckLogVO vo = new AccountCheckLogVO(
                "log-1",
                CheckType.LOGIN_CHECK,
                Instant.parse("2026-07-14T10:00:00Z"),
                CheckResult.SUCCESS,
                null,                       // category: 成功 = null
                "ok",
                null,                       // expireTime: 仅 EXPIRE_QUERY 用
                Instant.parse("2026-07-14T10:00:01Z"));
        assertThat(vo.category()).isNull();
        assertThat(vo.result()).isEqualTo(CheckResult.SUCCESS);
    }

    @Test
    @DisplayName("build fail log: category 必须保留具体枚举 (例 AUTH_FAIL)")
    void build_failLog_categoryPreserved() {
        AccountCheckLogVO vo = new AccountCheckLogVO(
                "log-2",
                CheckType.LOGIN_CHECK,
                Instant.parse("2026-07-14T10:00:00Z"),
                CheckResult.FAILED,
                FailureCategory.AUTH_FAIL,  // category: 失败 = 具体枚举
                "Auth fail",
                null,
                Instant.parse("2026-07-14T10:00:01Z"));
        assertThat(vo.category()).isEqualTo(FailureCategory.AUTH_FAIL);
    }

    @Test
    @DisplayName("build fail log: category 可为 NETWORK_ERROR / CONNECT_TIMEOUT 等")
    void build_failLog_otherCategories() {
        for (FailureCategory cat : FailureCategory.values()) {
            if (cat == FailureCategory.UNKNOWN) continue; // UNKNOWN 在 SUCCESS 路径以外也会出现, 单独测
            AccountCheckLogVO vo = new AccountCheckLogVO(
                    "log-" + cat.name(),
                    CheckType.LOGIN_CHECK,
                    Instant.now(),
                    CheckResult.FAILED,
                    cat,
                    "msg",
                    null,
                    Instant.now());
            assertThat(vo.category()).isEqualTo(cat);
        }
    }
}