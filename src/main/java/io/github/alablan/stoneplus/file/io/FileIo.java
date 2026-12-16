package io.github.alablan.stoneplus.file.io;

/**
 * 单个文件的读写抽象 (V13.5) — 让"预览 / 编辑保存"不必知道自己是走 SFTP 还是走 sudo.
 *
 * <h2>为什么需要这一层</h2>
 * 高权限通道不能复用 SFTP (SFTP 无法提权), 于是同一段业务逻辑要面对两套远端原语.
 * 如果在 Service 里写 {@code if (elevated) ... else ...}, 那么 <b>截断 / 编码 / CAS /
 * 类型探测</b> 这些"与通道无关"的规则就会各写两遍 —— 两份必然漂移, 而它们每一条
 * 都是"写坏生产文件"级别的约束 (GBK 被 UTF-8 重写、二进制被截断重写、丢失基线校验).
 * 所以把差异收敛到本接口的两个实现里, Service 只依赖接口.
 *
 * <h2>语义约定 (两个实现必须一致)</h2>
 * <ul>
 *   <li>{@link #stat} 按 <b>lstat</b> 语义 (软链按链接本身判定) — 与目录列表同口径</li>
 *   <li>{@link #md5} 拿不到可靠值时返回 {@code null}, <b>绝不用假值糊弄</b>:
 *       调用方 (CAS) 必须对 null 走拒绝路径</li>
 *   <li>{@link #overwrite} 必须<b>原地截断覆盖</b>, 不得"删了重建" —
 *       否则会静默改掉属主与权限位 (SPEC §4.6 硬约束 1)</li>
 *   <li>路径参数一律传 {@link #canonical} 的返回值, 不传用户输入</li>
 * </ul>
 *
 * <h2>生命周期</h2>
 * 一次请求一个实例 (内部持有一条 SSH 连接), 用完必须 {@link #close()}.
 *
 * @author Yanglf
 */
public interface FileIo extends AutoCloseable {

    /**
     * 规范化 + 越界校验 (PathGuard) — 返回 canonical 后的绝对路径.
     * <p>
     * 后续所有方法都要用这个返回值, 不要再用用户传入的原始路径.
     */
    String canonical(String requestedPath);

    /**
     * 远端属性 (lstat 语义).
     *
     * @throws io.github.alablan.stoneplus.common.exception.BusinessException 路径不存在 / 权限不足 / 连接异常
     */
    RemoteFileStat stat(String canonical);

    /** 远端 md5 (hex 小写); 命令不可用 / 文件不可读时返回 null */
    String md5(String canonical);

    /**
     * 读取文件前缀.
     *
     * @param maxBytes 最多读多少字节 (实现可以多读 1 字节以判定"是否还有更多")
     * @return 实际读到的字节 (可能少于 maxBytes)
     */
    byte[] readPrefix(String canonical, int maxBytes);

    /**
     * 按字节偏移读取一段内容 (V13.6) — tail / 增量跟进的唯一读入口.
     *
     * <h2>语义约定 (两个实现必须一致)</h2>
     * <ul>
     *   <li>{@code offset} 从 0 开始; {@code offset >= 文件大小} → 返回空数组</li>
     *   <li>返回字节数 {@code <= length}; 到达 EOF 时可以少于 {@code length}</li>
     *   <li><b>绝不超过 {@code length}</b> — 超出部分会被当成"下一块的内容",
     *       游标就会算错 (这是本原语最容易写错的一条; sudo 通道靠
     *       {@code | head -c length} 保证)</li>
     *   <li>行切分 / 游标推进 / 轮转判定<b>不在这里</b> —— 那是与通道无关的规则,
     *       必须在 Service 层只有一份 (与 {@link #md5} 返回 null 的口径同一哲学:
     *       通道只提供原语, 规则只有一份)</li>
     * </ul>
     *
     * @param offset 起始字节偏移 (0 起)
     * @param length 最多读多少字节 (int — 窗口 256KB 级, 不需要 long)
     * @return 实际读到的字节 (可能少于 length; offset 越过 EOF 时为空)
     */
    byte[] readRange(String canonical, long offset, int length);

    /** {@code file --mime-encoding} 探测; 不可用时返回 null (调用方退化为字节嗅探) */
    String mimeEncoding(String canonical);

    /**
     * 覆盖写 — 内容按调用方给编码后的字节原样落盘.
     *
     * @throws io.github.alablan.stoneplus.common.exception.BusinessException 写入失败 (含提权失败)
     */
    void overwrite(String canonical, byte[] content);

    /** 关连接 (幂等) */
    @Override
    void close();
}
