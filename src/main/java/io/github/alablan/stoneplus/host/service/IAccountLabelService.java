package io.github.alablan.stoneplus.host.service;

import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.host.entity.AccountLabel;

import java.util.List;

/**
 * 账号标签服务.
 * <p>
 * 标签贴在 SSH 账号上 (account 级), 与 {@link IHostLabelService} 是两套独立体系.
 * 关联由 {@link IHostAccountService#create} / {@link IHostAccountService#update} 维护.
 * <p>
 * 删除语义: 真删 + 业务层 cascade (删 account_label 同时清空 account_label_relation).
 *
 * @author Yanglf
 */
public interface IAccountLabelService {

    /** 创建标签; label_name 业务层校验唯一, DB 唯一键兜底 */
    AccountLabel create(AccountLabel label);

    /**
     * 按名称查标签, 不存在则自动创建 (随机色); 名称统一 strip + 小写.
     * 并发撞 {@code uk_label_name} 时复用对方刚建的记录.
     * <p>
     * 账号批量导入标签列专用 (2026-10-13), 镜像服务标签
     * {@code IProcessLabelService#findOrCreateByName}.
     */
    AccountLabel findOrCreateByName(String rawName);

    /** 更新标签; name 改了重新校验唯一, desc/color 部分更新 */
    AccountLabel update(String id, AccountLabel label);

    /** 真删标签, 业务层级联清空 account_label_relation */
    void delete(String id);

    /** 统计标签被多少个 account 引用 (供删除前提示) */
    long countUsage(String id);

    /** 通过主键查 (不存在抛 ACCOUNT_LABEL_NOT_FOUND) */
    AccountLabel getById(String id);

    /** 列出所有标签 (供前端下拉) */
    List<AccountLabel> list();

    /** 分页查询; keyword 同时模糊匹配 label_name 和 label_desc */
    PageResult<AccountLabel> page(PageQuery query, String keyword);
}
