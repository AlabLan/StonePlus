package io.github.alablan.stoneplus.host.service.impl;

import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.common.util.LabelNameUtils;
import io.github.alablan.stoneplus.host.entity.HostLabel;
import io.github.alablan.stoneplus.host.mapper.HostLabelMapper;
import io.github.alablan.stoneplus.host.mapper.HostLabelRelationMapper;
import io.github.alablan.stoneplus.host.service.IHostLabelService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 主机标签服务实现.
 * <p>
 * 真删 + 业务层级联:
 * <ol>
 *     <li>{@link #delete(String)} 在事务内: 先删 host_label_relation → 再删 host_label</li>
 * </ol>
 *
 * @author Yanglf
 */
@Service
@RequiredArgsConstructor
public class HostLabelServiceImpl extends ServiceImpl<HostLabelMapper, HostLabel> implements IHostLabelService {

    private final HostLabelRelationMapper labelRelationMapper;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public HostLabel create(HostLabel label) {
        // name 必填 + 规范化 (统一 trim + 小写, 防大小写变体标签混乱, 如 mysql / MYSQL)
        String name = LabelNameUtils.normalize(label.getLabelName());
        if (name == null || name.isBlank()) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR);
        }
        label.setLabelName(name);
        // 唯一性: DB 有 uk_label_name 唯一键, 这里先业务层校验给出友好提示
        Long count = baseMapper.selectCount(new LambdaQueryWrapper<HostLabel>()
                .eq(HostLabel::getLabelName, label.getLabelName()));
        if (count > 0) {
            throw new BusinessException(ResultCode.HOST_LABEL_NAME_DUPLICATE);
        }
        save(label);
        return label;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public HostLabel update(String id, HostLabel label) {
        HostLabel existing = getById(id);

        // name 规范化后再比较/存储: 统一小写, 避免把已小写标签改成大写变体
        if (label.getLabelName() != null) {
            String name = LabelNameUtils.normalize(label.getLabelName());
            if (name == null || name.isBlank()) {
                throw new BusinessException(ResultCode.VALIDATION_ERROR);
            }
            if (!name.equals(existing.getLabelName())) {
                // 改了要校验唯一性 (排除自己)
                Long count = baseMapper.selectCount(new LambdaQueryWrapper<HostLabel>()
                        .eq(HostLabel::getLabelName, name)
                        .ne(HostLabel::getId, id));
                if (count > 0) {
                    throw new BusinessException(ResultCode.HOST_LABEL_NAME_DUPLICATE);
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
        getById(id);  // 校验存在, 不存在抛 HOST_LABEL_NOT_FOUND 供前端 404 提示
        return labelRelationMapper.countByLabelId(id);
    }

    @Override
    public HostLabel getById(String id) {
        HostLabel label = getOne(new LambdaQueryWrapper<HostLabel>().eq(HostLabel::getId, id));
        if (label == null) throw new BusinessException(ResultCode.HOST_LABEL_NOT_FOUND);
        return label;
    }

    @Override
    public List<HostLabel> list() {
        // 字典序, 供前端下拉稳定展示
        return list(new LambdaQueryWrapper<HostLabel>().orderByAsc(HostLabel::getLabelName));
    }

    @Override
    public PageResult<HostLabel> page(PageQuery query, String keyword) {
        LambdaQueryWrapper<HostLabel> wrapper = new LambdaQueryWrapper<>();
        if (keyword != null && !keyword.isBlank()) {
            wrapper.like(HostLabel::getLabelName, keyword)
                    .or().like(HostLabel::getLabelDesc, keyword);
        }
        wrapper.orderByDesc(HostLabel::getUpdateTime);
        Page<HostLabel> page = page(query.toMybatisPage(), wrapper);
        return PageResult.of(page);
    }
}
