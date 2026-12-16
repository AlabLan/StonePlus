package io.github.alablan.stoneplus.common.base;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.Instant;

/**
 * 实体基类.
 * <p>
 * 提供主键、乐观锁、审计字段.
 * 所有需要 CRUD 的业务实体 (host / host_account / host_label 等) 必须继承此类.
 * <p>
 * <strong>无 update 需求的实体请继承 {@link CreateOnlyBaseEntity}</strong>
 * (事件记录 / 中间关联表 / 任务表, schema 没有 version / update_by / update_time 列).
 * <p>
 * <strong>不包含逻辑删除字段</strong>:
 * <ul>
 *     <li>{@code status} 字段表达"禁用"语义 (各实体按需定义)</li>
 *     <li>"真删"由 {@code removeById} 等方法直接 DELETE</li>
 *     <li>审计追溯走独立的 {@code audit_log} 表, 不靠软删除字段</li>
 * </ul>
 *
 * <h2>乐观锁 (@Version)</h2>
 * 每次 {@code updateById} 时 MyBatis-Plus 自动:
 * <ol>
 *     <li>SET 子句追加 {@code version = version + 1}</li>
 *     <li>WHERE 子句追加 {@code AND version = <oldValue>}</li>
 *     <li>影响行数 = 0 时抛 {@code OptimisticLockingFailureException}</li>
 * </ol>
 * 业务层无需手动处理, 由 {@code OptimisticLockerInnerInterceptor} 拦截.
 *
 * @author Yanglf
 */
@Data
public abstract class BaseEntity implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 主键 ID, 使用雪花算法生成 */
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private String id;

    /** 乐观锁版本号, 每次 update 自动 +1; 首次插入默认 1 */
    @Version
    @TableField(value = "version", fill = FieldFill.INSERT)
    private Integer version = 1;

    /** 创建时间 (UTC) */
    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private Instant createTime;

    /** 更新时间 (UTC) */
    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private Instant updateTime;

    /** 创建人 */
    @TableField(value = "create_by", fill = FieldFill.INSERT)
    private String createBy;

    /** 更新人 */
    @TableField(value = "update_by", fill = FieldFill.INSERT_UPDATE)
    private String updateBy;
}