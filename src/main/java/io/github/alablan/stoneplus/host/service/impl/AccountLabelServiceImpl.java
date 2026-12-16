package io.github.alablan.stoneplus.host.service.impl;

import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.common.util.LabelColors;
import io.github.alablan.stoneplus.common.util.LabelNameUtils;
import io.github.alablan.stoneplus.host.entity.AccountLabel;
import io.github.alablan.stoneplus.host.mapper.AccountLabelMapper;
import io.github.alablan.stoneplus.host.mapper.AccountLabelRelationMapper;
import io.github.alablan.stoneplus.host.service.IAccountLabelService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 账号标签服务实现.
 * <p>
 * 镜像 {@link HostLabelServiceImpl} 的独立标签体系:
 * <ol>
 *     <li>{@link #delete(String)} 在事务内: 先删 account_label_relation → 再删 account_label</li>
 * </ol>
 *
 * @author Yanglf
 */
@Service
@RequiredArgsConstructor
public class AccountLabelServiceImpl extends ServiceImpl<AccountLabelMapper, AccountLabel>
        implements IAccountLabelService {

    private final AccountLabelRelationMapper labelRelationMapper;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AccountLabel create(AccountLabel label) {
        // name 必填 + 规范化 (统一 trim + 小写, 防大小写变体标签混乱, 如 mysql / MYSQL)
        String name = LabelNameUtils.normalize(label.getLabelName());
        if (name == null || name.isBlank()) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR);
        }
        label.setLabelName(name);
        // 唯一性: DB 有 uk_label_name 唯一键, 这里先业务层校验给出友好提示
        Long count = baseMapper.selectCount(new LambdaQueryWrapper<AccountLabel>()
                .eq(AccountLabel::getLabelName, label.getLabelName()));
        if (count > 0) {
            throw new BusinessException(ResultCode.ACCOUNT_LABEL_NAME_DUPLICATE);
        }
        save(label);
        return label;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AccountLabel findOrCreateByName(String rawName) {
        // 入口先 strip (覆盖全角空格 U+3000 / NBSP) 再 normalize (trim + 小写) —
        // LabelNameUtils.normalize 用 trim(), 剥不掉全角空白 (passwordPolicy 同款坑)
        String name = LabelNameUtils.normalize(rawName == null ? null : rawName.strip());
        if (name == null || name.isBlank()) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR, "标签名不能为空");
        }
        AccountLabel existing = getOne(new LambdaQueryWrapper<AccountLabel>()
                .eq(AccountLabel::getLabelName, name), false);
        if (existing != null) {
            return existing;
        }
        AccountLabel label = new AccountLabel();
        label.setLabelName(name);
        label.setColor(LabelColors.random());
        try {
            save(label);
            return label;
        } catch (DuplicateKeyException e) {
            // 并发兜底: uk_label_name 撞唯一键 = 别的线程刚建好, 复用之 (findOrCreate 语义)
            return getOne(new LambdaQueryWrapper<AccountLabel>()
                    .eq(AccountLabel::getLabelName, name), false);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AccountLabel update(String id, AccountLabel label) {
        AccountLabel existing = getById(id);

        // name 规范化后再比较/存储: 统一小写, 避免把已小写标签改成大写变体
        if (label.getLabelName() != null) {
            String name = LabelNameUtils.normalize(label.getLabelName());
            if (name == null || name.isBlank()) {
                throw new BusinessException(ResultCode.VALIDATION_ERROR);
            }
            if (!name.equals(existing.getLabelName())) {
                // 改了要校验唯一性 (排除自己)
                Long count = baseMapper.selectCount(new LambdaQueryWrapper<AccountLabel>()
                        .eq(AccountLabel::getLabelName, name)
                        .ne(AccountLabel::getId, id));
                if (count > 0) {
                    throw new BusinessException(ResultCode.ACCOUNT_LABEL_NAME_DUPLICATE);
                }
                existing.setLabelName(name);
            }
        }
        // desc / color 部分更新: null 不动 (前端无法表达"清空")
        if (label.getLabelDesc() != null) existing.setLabelDesc(label.getLabelDesc());
        if (label.getColor() != null) existing.setColor(label.getColor());

        updateById(existing);
        return existing;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(String id) {
        getById(id);  // 校验存在
        // 业务层级联 (无 FK, 由事务保证一致性): 先清关联, 再删标签本身
        labelRelationMapper.deleteByLabelId(id);
        removeById(id);
    }

    @Override
    public long countUsage(String id) {
        getById(id);  // 校验存在, 不存在抛 ACCOUNT_LABEL_NOT_FOUND 供前端 404 提示
        return labelRelationMapper.countByLabelId(id);
    }

    @Override
    public AccountLabel getById(String id) {
        AccountLabel label = getOne(new LambdaQueryWrapper<AccountLabel>().eq(AccountLabel::getId, id));
        if (label == null) throw new BusinessException(ResultCode.ACCOUNT_LABEL_NOT_FOUND);
        return label;
    }

    @Override
    public List<AccountLabel> list() {
        // 字典序, 供前端下拉稳定展示
        return list(new LambdaQueryWrapper<AccountLabel>().orderByAsc(AccountLabel::getLabelName));
    }

    @Override
    public PageResult<AccountLabel> page(PageQuery query, String keyword) {
        LambdaQueryWrapper<AccountLabel> wrapper = new LambdaQueryWrapper<>();
        if (keyword != null && !keyword.isBlank()) {
            wrapper.like(AccountLabel::getLabelName, keyword)
                    .or().like(AccountLabel::getLabelDesc, keyword);
        }
        wrapper.orderByDesc(AccountLabel::getUpdateTime);
        Page<AccountLabel> page = page(query.toMybatisPage(), wrapper);
        return PageResult.of(page);
    }
}
