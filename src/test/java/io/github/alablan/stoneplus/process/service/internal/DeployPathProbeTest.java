package io.github.alablan.stoneplus.process.service.internal;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransport;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransportFactory;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.host.mapper.HostMapper;
import io.github.alablan.stoneplus.process.dto.DeployPathCheckResult;
import org.apache.sshd.sftp.common.SftpConstants;
import org.apache.sshd.sftp.common.SftpException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link DeployPathProbe} 单测 — 五态结果 + 归属校验 (mock factory/transport, 不连真机).
 * <p>
 * 锁定语义: 结果仅提示不拦截 (任何情况不抛异常) + 权限拒绝视为存在 + 连不上放行为 UNREACHABLE.
 *
 * @author Yanglf
 */
@ExtendWith(MockitoExtension.class)
class DeployPathProbeTest {

    @Mock
    private RemoteFileTransportFactory factory;
    @Mock
    private HostMapper hostMapper;
    @Mock
    private HostAccountMapper accountMapper;

    private DeployPathProbe probe;

    @BeforeEach
    void setUp() {
        probe = new DeployPathProbe(factory, hostMapper, accountMapper);
    }

    @Test
    void relativePath_invalid_withoutSsh() {
        // 相对路径: 文件管理服务入口进不去, 提前拦截 — 且不触发任何 SSH
        DeployPathCheckResult r = probe.check("h1", "a1", "opt/myapp");

        assertThat(r.status()).isEqualTo(DeployPathCheckResult.Status.INVALID);
        assertThat(r.message()).contains("绝对路径");
        verifyNoInteractions(factory);
    }

    @Test
    void hostMissingOrDisabled_invalid() {
        when(hostMapper.selectById("h1")).thenReturn(null);
        assertThat(probe.check("h1", "a1", "/opt/myapp").status())
                .isEqualTo(DeployPathCheckResult.Status.INVALID);

        Host disabled = host();
        disabled.setStatus(HostStatus.DISABLED);
        when(hostMapper.selectById("h1")).thenReturn(disabled);
        assertThat(probe.check("h1", "a1", "/opt/myapp").status())
                .isEqualTo(DeployPathCheckResult.Status.INVALID);
    }

    @Test
    void accountMissingOrNotBelong_invalid() {
        when(hostMapper.selectById("h1")).thenReturn(host());
        when(accountMapper.selectById("a1")).thenReturn(null);
        assertThat(probe.check("h1", "a1", "/opt/myapp").status())
                .isEqualTo(DeployPathCheckResult.Status.INVALID);

        HostAccount foreign = account();
        foreign.setHostId("other-host");
        when(accountMapper.selectById("a1")).thenReturn(foreign);
        assertThat(probe.check("h1", "a1", "/opt/myapp").status())
                .isEqualTo(DeployPathCheckResult.Status.INVALID);
    }

    @Test
    void statOk_exists() throws Exception {
        stubHappyPath();
        when(transport.stat("/opt/myapp")).thenReturn(null);

        DeployPathCheckResult r = probe.check("h1", "a1", "/opt/myapp");

        assertThat(r.status()).isEqualTo(DeployPathCheckResult.Status.EXISTS);
        assertThat(r.message()).contains("appuser").contains("可访问");
    }

    @Test
    void noSuchFile_notFound() throws Exception {
        stubHappyPath();
        when(transport.stat("/opt/myapp"))
                .thenThrow(new SftpException(SftpConstants.SSH_FX_NO_SUCH_FILE, "no such file"));

        DeployPathCheckResult r = probe.check("h1", "a1", "/opt/myapp");

        assertThat(r.status()).isEqualTo(DeployPathCheckResult.Status.NOT_FOUND);
        assertThat(r.message()).contains("不存在");
    }

    @Test
    void permissionDenied_noAccess_butTreatedAsExisting() throws Exception {
        // 目录存在但无权 stat — "存在"是客观事实, 只提示不判不存在
        stubHappyPath();
        when(transport.stat("/opt/myapp"))
                .thenThrow(new SftpException(SftpConstants.SSH_FX_PERMISSION_DENIED, "permission denied"));

        DeployPathCheckResult r = probe.check("h1", "a1", "/opt/myapp");

        assertThat(r.status()).isEqualTo(DeployPathCheckResult.Status.NO_ACCESS);
        assertThat(r.message()).contains("存在").contains("无权访问");
    }

    @Test
    void otherSftpError_unreachable() throws Exception {
        stubHappyPath();
        when(transport.stat("/opt/myapp"))
                .thenThrow(new SftpException(SftpConstants.SSH_FX_FAILURE, "failure"));

        assertThat(probe.check("h1", "a1", "/opt/myapp").status())
                .isEqualTo(DeployPathCheckResult.Status.UNREACHABLE);
    }

    @Test
    void connectOrAuthFailure_unreachable_withReason() {
        // factory.open 抛连接/认证失败三要素文案 → UNREACHABLE + 原因透出 (不拦截)
        when(hostMapper.selectById("h1")).thenReturn(host());
        when(accountMapper.selectById("a1")).thenReturn(account());
        when(factory.open(any()))
                .thenThrow(new BusinessException(io.github.alablan.stoneplus.common.response.ResultCode.HOST_CONNECT_FAILED,
                        "SSH 连接失败: appuser@1.2.3.4:22"));

        DeployPathCheckResult r = probe.check("h1", "a1", "/opt/myapp");

        assertThat(r.status()).isEqualTo(DeployPathCheckResult.Status.UNREACHABLE);
        assertThat(r.message()).contains("SSH 连接失败").contains("不影响保存");
    }

    @Test
    void unexpectedException_unreachable() throws Exception {
        stubHappyPath();
        when(transport.stat("/opt/myapp")).thenThrow(new RuntimeException("boom"));

        assertThat(probe.check("h1", "a1", "/opt/myapp").status())
                .isEqualTo(DeployPathCheckResult.Status.UNREACHABLE);
    }

    // ============== helper ==============

    @Mock
    private RemoteFileTransport transport;

    private Host host() {
        Host h = new Host();
        h.setId("h1");
        h.setIp("1.2.3.4");
        h.setSshPort(22);
        h.setStatus(HostStatus.VERIFIED);
        return h;
    }

    private HostAccount account() {
        HostAccount a = new HostAccount();
        a.setId("a1");
        a.setHostId("h1");
        a.setUsername("appuser");
        return a;
    }

    private void stubHappyPath() {
        when(hostMapper.selectById("h1")).thenReturn(host());
        when(accountMapper.selectById("a1")).thenReturn(account());
        when(factory.open(any())).thenReturn(transport);
    }
}
