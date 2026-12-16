package io.github.alablan.stoneplus.common.base;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.Instant;

/**
 * "只创建" 实体基类.
 * <p>
 * 适用于业务上无 update 需求的实体 (事件记录 / 中间关联表 / 任务表 等), 配套 schema 设计
 * 仅有 {@code id} + {@code create_time} 两列, 不带 {@code version} / {@code create_by}
 * / {@code update_by} / {@code update_time}.
 * <p>
 * 与 {@link BaseEntity} 的差异:
 * <ul>
 *     <li>{@link BaseEntity} 持有 version + createTime + updateTime + createBy + updateBy
 *     (5 个审计字段), 适用于常规业务实体的 CRUD</li>
 *     <li>{@code CreateOnlyBaseEntity} 只持有 id + createTime, 适用于 insert-only 场景</li>
 * </ul>
 *
 * <h2>时间字段自动填充</h2>
 * {@link #createTime} 标了 {@link FieldFill#INSERT}, 由 {@link AuditFillHandler} 在
 * {@code baseMapper.insert()} 时自动填当前 UTC 时刻. 业务代码不需要再手动 set.
 * <p>
 * 写入路径走自定义手写 SQL 时 (如批量插入), 业务代码仍需在实体上 set {@code createTime},
 * 或者由 mapper 端用 NOW() 显式写入.
 *
 * <h2>使用示例</h2>
 * <pre>{@code
 * @Data
 * @TableName("host_label_relation")
 * public class HostLabelRelation extends CreateOnlyBaseEntity {
 *     @TableField("host_id")
 *     private String hostId;
 *     @TableField("label_id")
 *     private String labelId;
 * }
 * }</pre>
 *
 * @author Yanglf
 */
@Data
public abstract class CreateOnlyBaseEntity implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 主键 ID, 使用雪花算法生成 */
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private String id;

    /** 创建时间 (UTC), 由 {@link AuditFillHandler} 自动填 */
    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private Instant createTime;
}
