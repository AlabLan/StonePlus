package io.github.alablan.stoneplus.file.service;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.file.dto.FileScope;
import io.github.alablan.stoneplus.file.elevated.SudoCommands;
import io.github.alablan.stoneplus.file.elevated.SudoSession;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransport;
import org.apache.sshd.sftp.common.SftpConstants;
import org.apache.sshd.sftp.common.SftpException;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.Set;

/**
 * 路径守卫 — 每一条入站路径都要过这一关, 无一例外 (SPEC_FILE_MANAGEMENT §2.4).
 * <p>
 * <b>为什么必须用 canonicalPath 而不是字符串处理</b>: 部署目录下放一个指向 /etc 的软链,
 * 纯字符串 {@code ..} 过滤完全拦不住. {@code canonicalPath} 是协议层解析, 能拿到真实落点.
 * <p>
 * allowEscape == true (主机入口) 时仍要调用 canonicalPath — 不是为了拦越界,
 * 而是为了把路径规范化, 避免 {@code //}、{@code /./} 等形态绕过后续字符串比较.
 *
 * @author Yanglf
 */
@Component
public class PathGuard {

    /**
     * 系统虚拟目录黑名单 — 列目录/读写请求命中直接拒绝并说明原因.
     * 这些目录内容 procfs/sysfs 生成, 大小恒为 0 且 SFTP 读取行为怪异, 拒绝比兼容便宜.
     */
    private static final Set<String> FORBIDDEN_ROOTS = Set.of("/proc", "/sys", "/dev", "/run");

    /**
     * 规范化 + 越界校验.
     *
     * @param transport     已认证通道
     * @param scope         入口作用域
     * @param requestedPath 用户传入的绝对路径
     * @return canonical 后的路径 — <b>后续所有操作一律用返回值, 不用用户传入值</b>
     * @throws BusinessException FILE_PATH_INVALID / FILE_NOT_FOUND / FILE_PERMISSION_DENIED
     *                          / FILE_PATH_OUT_OF_SCOPE
     */
    public String guard(RemoteFileTransport transport, FileScope scope, String requestedPath) {
        validateRequested(requestedPath);

        String canonical;
        try {
            canonical = transport.canonicalPath(requestedPath);
        } catch (SftpException e) {
            if (e.getStatus() == SftpConstants.SSH_FX_NO_SUCH_FILE) {
                throw new BusinessException(ResultCode.FILE_NOT_FOUND,
                        FileErrorTranslator.message("访问", scope.identity().user(), requestedPath, "路径不存在", e.getStatus()), e);
            }
            if (e.getStatus() == SftpConstants.SSH_FX_PERMISSION_DENIED) {
                throw new BusinessException(ResultCode.FILE_PERMISSION_DENIED,
                        FileErrorTranslator.message("访问", scope.identity().user(), requestedPath, "权限不足", e.getStatus()), e);
            }
            throw FileErrorTranslator.translate(e, "访问", scope.identity().user(), requestedPath);
        } catch (IOException e) {
            throw FileErrorTranslator.translate(e, "访问", scope.identity().user(), requestedPath);
        }

        return assertSafe(canonical, requestedPath, scope);
    }

    /**
     * 高权限通道的规范化 + 越界校验 (V13.5).
     * <p>
     * <b>为什么不能复用 {@link #guard}</b>: 它依赖 SFTP 的 {@code canonicalPath}. 高权限模式
     * 存在的理由就是登录用户读不了那些目录 (0700 的 {@code /root} 连 {@code +x} 都没有),
     * 而 SFTP 侧解析路径要逐级走目录, 直接 {@code SSH_FX_PERMISSION_DENIED} ——
     * 越是需要提权的路径越解析不了. 所以改由提权后的 {@code readlink -f} 在远端解析.
     * <p>
     * <b>黑名单与越界判定必须原样保留, 且比普通通道更关键</b>: 提权之后
     * {@code /proc/sysrq-trigger} 之类的写操作能直接把机器搞死 —— root 身份下这一层是唯一防线.
     * 两条通道共用 {@link #assertSafe} 一份实现, 不从这里分叉.
     * <p>
     * <b>一处语义差异要记住</b>: GNU {@code readlink -f} 允许"最后一段不存在"(仍返回 0),
     * 而 SFTP 的 realpath 要求整条路径存在. 所以高权限下"路径不存在"由后续 stat 报
     * FILE_NOT_FOUND, 不由本方法报 —— 对不存在的路径做越界判定反而是我们要的
     * (保存 / 落点校验要在"目标可能还不存在"时也能拦住越界).
     *
     * @param sudo 已建立的提权会话
     */
    public String guardElevated(SudoSession sudo, FileScope scope, String requestedPath) {
        validateRequested(requestedPath);

        String canonical;
        try {
            RemoteFileTransport.RawExecResult r = sudo.run(SudoCommands.readlinkF(requestedPath));
            // 先分清责任方: 提权坏了要报提权, 不能伪装成"路径不存在"
            sudo.assertSudoOk(r, "解析路径", requestedPath);
            canonical = r.stdoutText().trim();
        } catch (IOException e) {
            throw FileErrorTranslator.translate(e, "访问", scope.identity().user(), requestedPath);
        }
        if (canonical.isEmpty()) {
            throw new BusinessException(ResultCode.FILE_NOT_FOUND,
                    FileErrorTranslator.message("访问", scope.identity().user(), requestedPath,
                            "路径不存在或无法解析", 0));
        }
        return assertSafe(canonical, requestedPath, scope);
    }

    /** 入参形态校验 — 两条通道同一份 (空 / 相对路径一律拒绝) */
    private void validateRequested(String requestedPath) {
        if (requestedPath == null || requestedPath.isBlank()) {
            throw new BusinessException(ResultCode.FILE_PATH_INVALID, "路径不能为空");
        }
        if (!requestedPath.startsWith("/")) {
            throw new BusinessException(ResultCode.FILE_PATH_INVALID,
                    "路径必须是绝对路径: " + requestedPath);
        }
    }

    /**
     * canonical 之后的公共校验 — 黑名单 + 服务入口锁死.
     * <p>
     * 对 canonical (而非用户输入) 判定: 防 {@code /proc} 之外的各种别名绕过.
     */
    private String assertSafe(String canonical, String requestedPath, FileScope scope) {
        for (String forbidden : FORBIDDEN_ROOTS) {
            if (canonical.equals(forbidden) || canonical.startsWith(forbidden + "/")) {
                throw new BusinessException(ResultCode.FILE_PATH_INVALID,
                        "系统虚拟目录 (" + forbidden + ") 不允许通过文件管理访问, 请使用终端");
            }
        }

        // 服务入口锁死: canonical 必须等于 root 或位于 root 之下
        if (!scope.allowEscape()) {
            String root = scope.root();
            boolean inside = canonical.equals(root) || canonical.startsWith(root + "/");
            if (!inside) {
                // §11.2.4: 把软链真实落点讲清楚, 否则用户以为平台 bug
                throw new BusinessException(ResultCode.FILE_PATH_OUT_OF_SCOPE,
                        (canonical.equals(requestedPath)
                                ? "该路径"
                                : "该路径经符号链接解析后真实落点为 " + canonical)
                                + ", 超出服务入口的允许范围 " + root
                                + "。服务入口的根目录锁死为部署目录, 不可越界");
            }
        }
        return canonical;
    }

    /**
     * 执行阶段的轻量校验 — 删除重新遍历产生的子路径天然由服务端构造 (root + "/" + name),
     * 前缀断言 + 逐条 lstat 类型复核 (FileDeleteService) 取代逐条 canonicalPath
     * (后者是 N 次往返, 对删除操作不增加实际安全性: 删除软链条目 remove() 只删链接本身).
     */
    public void assertWithinScope(FileScope scope, String itemPath) {
        if (!scope.allowEscape() && !(itemPath.equals(scope.root()) || itemPath.startsWith(scope.root() + "/"))) {
            throw new BusinessException(ResultCode.FILE_PATH_OUT_OF_SCOPE,
                    "路径 " + itemPath + " 超出允许范围 " + scope.root() + ", 已整批中止删除");
        }
    }
}
