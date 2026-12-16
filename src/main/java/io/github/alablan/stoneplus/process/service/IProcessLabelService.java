package io.github.alablan.stoneplus.process.service;

import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.process.entity.ProcessLabel;

import java.util.List;

/**
 * 服务标签服务.
 * <p>
 * 标签贴在服务纳管 (process_managed) 上, 关联由
 * {@link IProcessManagedService#updateLabels} 维护 (1:n, 全量替换).
 * <p>
 * 删除语义: 真删 + 业务层 cascade (删 process_label 同时清空 process_label_relation).
 *
 * @author Yanglf
 */
public interface IProcessLabelService {

    /** 创建标签; label_name 业务层校验唯一, DB 唯一键兜底 */
    ProcessLabel create(ProcessLabel label);

    /**
     * 按名称查找标签, 不存在则自动创建 (颜色随机).
     * <p>
     * 服务导入 (批量建草稿) 专用: 名称经 {@link io.github.alablan.stoneplus.common.util.LabelNameUtils#normalize}
     * 规范化 (trim + 小写, 调用方需在结果说明中提示用户"名称自动转小写");
     * 并发场景下 DB 唯一键 {@code uk_label_name} 兜底 — 撞唯一键视为"别的线程刚建好", 复用之.
     *
     * @return 查到或新建的标签 (id 非空)
     */
    ProcessLabel findOrCreateByName(String rawName);

    /** 更新标签; name 改了重新校验唯一, desc/color 部分更新 */
    ProcessLabel update(String id, ProcessLabel label);

    /** 真删标签, 业务层级联清空 process_label_relation */
    void delete(String id);

    /** 统计标签被多少个服务引用 (供删除前提示) */
    long countUsage(String id);

    /** 通过主键查 (不存在抛 PROCESS_LABEL_NOT_FOUND) */
    ProcessLabel getById(String id);

    /** 列出所有标签 (供前端下拉) */
    List<ProcessLabel> list();

    /** 分页查询; keyword 同时模糊匹配 label_name 和 label_desc */
    PageResult<ProcessLabel> page(PageQuery query, String keyword);
}
