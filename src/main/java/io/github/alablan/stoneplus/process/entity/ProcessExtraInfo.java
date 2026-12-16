package io.github.alablan.stoneplus.process.entity;

import io.github.alablan.stoneplus.common.base.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;
import java.time.Instant;

/**
 * 进程扩展信息快照 (1:1 纳管, 展示专用).
 * <p>
 * 由 {@code processDetailCollect} op (定时批量) / {@code POST /process/{id}/collect-detail}
 * (同步手动) 写入, {@code GET /process/{id}/extra-info} 读取. <strong>只展示, 不参与任何
 * 业务判定</strong> — 与 process_managed 的 5 身份字段 (fillIdentity/clearIdentity 生命周期)
 * 完全解耦: 进程离开 ACTIVE 本表数据原样保留, 由 JSON 内 {@code collectedAt} 自证数据时刻.
 * <p>
 * 独立成表而非纳管主表加列 (2026-11-28 定稿): OB 上大 LOB 周期重写对热表的写放大隔离 +
 * 分页查询不拖大字段 + 纳管主表零 ALTER (回滚 = 删表). 详见 V40 迁移头注.
 * <p>
 * {@code extraInfoJson} 形态见
 * {@link io.github.alablan.stoneplus.process.dto.ProcessDetailSnapshot};
 * {@code collectedAt} 与 JSON 内 {@code collectedAt} 同源冗余, 免解析即可展示/排序.
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("process_extra_info")
public class ProcessExtraInfo extends BaseEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 所属 process_managed.id (逻辑外键, uk_process_id 唯一) */
    @TableField("process_id")
    private String processId;

    /** 扩展信息快照 JSON (ProcessDetailSnapshot 序列化) */
    @TableField("extra_info_json")
    private String extraInfoJson;

    /** 最近采集时刻 UTC */
    @TableField("collected_at")
    private Instant collectedAt;
}
