package io.github.alablan.stoneplus.unit;

import io.github.alablan.stoneplus.host.entity.CreatedSource;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.host.service.HostDefaults;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link HostDefaults#apply} 字段填充语义单元测试.
 * <p>
 * 关键不变量:
 * <ul>
 *   <li>已显式设置的非空字段不被覆盖</li>
 *   <li>null 字段填充默认值 (sshPort=22, osType=Linux, status=UNVERIFIED, createdSource=source 或 MANUAL)</li>
 *   <li>source=null → MANUAL</li>
 *   <li>host=null → IAE</li>
 * </ul>
 *
 * @author Yanglf
 */
class HostDefaultsTest {

    @Test
    @DisplayName("全部 null 字段: 填默认 sshPort=22, osType=Linux, status=UNVERIFIED, createdSource=MANUAL")
    void allNullFieldsFilled() {
        Host host = new Host();
        HostDefaults.apply(host, CreatedSource.MANUAL);

        assertThat(host.getSshPort()).isEqualTo(22);
        assertThat(host.getOsType()).isEqualTo("Linux");
        assertThat(host.getStatus()).isEqualTo(HostStatus.UNVERIFIED);
        assertThat(host.getCreatedSource()).isEqualTo(CreatedSource.MANUAL);
    }

    @Test
    @DisplayName("已设置字段: 保留, 不覆盖")
    void alreadySetFieldsPreserved() {
        Host host = new Host();
        host.setSshPort(2222);
        host.setOsType("Ubuntu");
        host.setStatus(HostStatus.VERIFIED);
        // createdSource 由 apply 强制覆盖 (每次都设)

        HostDefaults.apply(host, CreatedSource.IMPORT);

        assertThat(host.getSshPort()).isEqualTo(2222);
        assertThat(host.getOsType()).isEqualTo("Ubuntu");
        assertThat(host.getStatus()).isEqualTo(HostStatus.VERIFIED);
        assertThat(host.getCreatedSource()).isEqualTo(CreatedSource.IMPORT);
    }

    @Test
    @DisplayName("空白字符串 osType 视为 null, 被 'Linux' 覆盖")
    void blankOsTypeOverwritten() {
        Host host = new Host();
        host.setOsType("   ");

        HostDefaults.apply(host, null);

        assertThat(host.getOsType()).isEqualTo("Linux");
    }

    @Test
    @DisplayName("source=null → 视为 MANUAL")
    void nullSourceTreatedAsManual() {
        Host host = new Host();
        HostDefaults.apply(host, null);

        assertThat(host.getCreatedSource()).isEqualTo(CreatedSource.MANUAL);
    }

    @Test
    @DisplayName("source=IMPORT 走 IMPORT")
    void importSourcePreserved() {
        Host host = new Host();
        HostDefaults.apply(host, CreatedSource.IMPORT);

        assertThat(host.getCreatedSource()).isEqualTo(CreatedSource.IMPORT);
    }

    @Test
    @DisplayName("host=null → IllegalArgumentException")
    void nullHostThrows() {
        assertThatThrownBy(() -> HostDefaults.apply(null, CreatedSource.MANUAL))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("host 不能为 null");
    }

    @Test
    @DisplayName("幂等: 多次 apply 不会改坏 (第二次 sshPort=22 不会被改成 22 以外的数)")
    void idempotent() {
        Host host = new Host();
        HostDefaults.apply(host, CreatedSource.MANUAL);
        int firstPort = host.getSshPort();

        HostDefaults.apply(host, CreatedSource.MANUAL);
        assertThat(host.getSshPort()).isEqualTo(firstPort);
    }
}
