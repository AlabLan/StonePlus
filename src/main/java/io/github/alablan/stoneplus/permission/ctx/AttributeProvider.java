package io.github.alablan.stoneplus.permission.ctx;

import java.util.List;
import java.util.Map;

/**
 * ABAC 属性提供者 SPI (SPEC_PERMISSION_SYSTEM §Phase 3).
 * <p>
 * 契约:
 * <ul>
 *     <li>{@link #declare()} 的 key 必须点分层且全局唯一 (ContextAssembler 汇总,
 *         作为条件编辑器可引用的合法左值全集)</li>
 *     <li>{@link #collect(AttributeCollectContext)} 返回扁平键值 ({@code "user.role" → "ADMIN"}),
 *         由 {@link ContextAssembler} 嵌套成 Aviator 可导航的 Map;
 *         取不到值的场景返回部分键即可 (不填 null)</li>
 *     <li>实现不得抛业务异常 — 单个维度失败不应拖垮整个判定</li>
 * </ul>
 *
 * @author Yanglf
 */
public interface AttributeProvider {

    /** 声明该维度提供的属性元数据. */
    List<AttributeMeta> declare();

    /** 按上下文采集属性值 (扁平键). */
    Map<String, Object> collect(AttributeCollectContext context);
}
