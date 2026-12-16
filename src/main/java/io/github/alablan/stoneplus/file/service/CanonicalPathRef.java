package io.github.alablan.stoneplus.file.service;

/**
 * canonical 路径回传通道 — 服务层在 PathGuard 通过后回填真实落点,
 * Controller 审计<b>成功</b>记录使用它 (SPEC_FILE_MANAGEMENT §9.2: path = 操作路径, canonical 后).
 * <p>
 * 为什么不用返回值携带: 返回类型是前端 API 契约 (DTO), 审计是旁路关注点, 不应挤进契约;
 * 为什么不用 ThreadLocal: 显式参数可测且无泄漏风险 (每请求一个实例, 生命周期与请求同).
 * <p>
 * 失败路径 canonical 未知 (PathGuard 未通过 / 回填前失败) — 审计回退记请求原始 path,
 * 定位价值弱于没有记录, 但仍可关联到同一次操作的请求参数.
 *
 * @author Yanglf
 */
public final class CanonicalPathRef {

    private String canonical;

    /**
     * 服务层在 PathGuard 通过后调用.
     * 上传 / 建目录等会先回填目录 canonical、算出最终落点后再覆盖回填完整目标路径.
     *
     * @param canonicalPath canonical 后的路径 (含文件名时为最终落点)
     */
    public void set(String canonicalPath) {
        this.canonical = canonicalPath;
    }

    /** @return 回填值; 未回填返回 null */
    public String get() {
        return canonical;
    }
}
