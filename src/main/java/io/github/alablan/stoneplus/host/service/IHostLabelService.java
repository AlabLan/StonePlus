package io.github.alablan.stoneplus.host.service;

import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.host.entity.HostLabel;

import java.util.List;

/**
 * 主机标签服务.
 * <p>
 * 标签贴在 host 上 (host 级), 不贴在账号. 关联由 {@link IHostService#create} / {@link IHostService#update} 维护.
 * <p>
 * 删除语义: 真删 + 业务层 cascade (删 host_label 同时清空 host_label_relation).
 *
 * @author Yanglf
 */
public interface IHostLabelService {

    /** 创建标签; label_name 业务层校验唯一, DB 唯一键兜底 */
    HostLabel create(HostLabel label);

    /** 更新标签; name 改了重新校验唯一, desc/color 部分更新 */
    HostLabel update(String id, HostLabel label);

    /** 真删标签, 业务层级联清空 host_label_relation */
    void delete(String id);

    /** 统计标签被多少台 host 引用 (供删除前提示) */
    long countUsage(String id);

    /** 通过主键查 (不存在抛 HOST_LABEL_NOT_FOUND) */
    HostLabel getById(String id);

    /** 列出所有标签 (供前端下拉) */
    List<HostLabel> list();

    /** 分页查询; keyword 同时模糊匹配 label_name 和 label_desc */
    PageResult<HostLabel> page(PageQuery query, String keyword);
}
