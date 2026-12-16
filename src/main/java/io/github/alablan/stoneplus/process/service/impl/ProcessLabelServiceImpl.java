package io.github.alablan.stoneplus.process.service.impl;

import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.common.util.LabelColors;
import io.github.alablan.stoneplus.common.util.LabelNameUtils;
import io.github.alablan.stoneplus.process.entity.ProcessLabel;
import io.github.alablan.stoneplus.process.mapper.ProcessLabelMapper;
import io.github.alablan.stoneplus.process.mapper.ProcessLabelRelationMapper;
import io.github.alablan.stoneplus.process.service.IProcessLabelService;
import io.github.alablan.stoneplus.systemd.mapper.SystemdLabelRelationMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 服务标签服务实现 (镜像 {@code HostLabelServiceImpl}).
 * <p>
 * 标签定义被进程纳管与 systemd 服务纳管共用 ({@code process_label} 单表定义,
 * 关联表各自独立: {@code process_label_relation} / {@code systemd_label_relation}).
 * <p>
 * 真删 + 业务层级联:
 * <ol>
 *     <li>{@link #delete(String)} 在事务内: 先删两张关联表 → 再删 process_label</li>
 * </ol>
 *
 * @author Yanglf
 */
@Service
@RequiredArgsConstructor
public class ProcessLabelServiceImpl extends ServiceImpl<ProcessLabelMapper, ProcessLabel>
        implements IProcessLabelService {

    private final ProcessLabelRelationMapper labelRelationMapper;
    private final SystemdLabelRelationMapper systemdLabelRelationMapper;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProcessLabel create(ProcessLabel label) {
        // name 必填 + 规范化 (统一 trim + 小写, 防大小写变体标签混乱, 如 mysql / MYSQL)
        String name = LabelNameUtils.normalize(label.getLabelName());
        if (name == null || name.isBlank()) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR);
        }
        label.setLabelName(name);
        // 唯一性: DB 有 uk_label_name 唯一键, 这里先业务层校验给出友好提示
        Long count = baseMapper.selectCount(new LambdaQueryWrapper<ProcessLabel>()
                .eq(ProcessLabel::getLabelName, label.getLabelName()));
        if (count > 0) {
            throw new BusinessException(ResultCode.PROCESS_LABEL_NAME_DUPLICATE);
        }
        save(label);
        return label;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProcessLabel findOrCreateByName(String rawName) {
        // 入口先 strip (覆盖全角空格 U+3000 / NBSP) 再 normalize (trim + 小写) —
        // LabelNameUtils.normalize 用 trim(), 剥不掉全角空白 (passwordPolicy 同款坑)
        String name = LabelNameUtils.normalize(rawName == null ? null : rawName.strip());
        if (name == null || name.isBlank()) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR, "标签名不能为空");
        }
        ProcessLabel existing = getOne(new LambdaQueryWrapper<ProcessLabel>()
                .eq(ProcessLabel::getLabelName, name), false);
        if (existing != null) {
            return existing;
        }
        ProcessLabel label = new ProcessLabel();
        label.setLabelName(name);
        label.setColor(LabelColors.random());
        try {
            save(label);
            return label;
        } catch (DuplicateKeyException e) {
            // 并发兜底: uk_label_name 撞唯一键 = 别的线程刚建好, 复用之 (findOrCreate 语义)
            return getOne(new LambdaQueryWrapper<ProcessLabel>()
                    .eq(ProcessLabel::getLabelName, name), false);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProcessLabel update(String id, ProcessLabel label) {
        ProcessLabel existing = getById(id);

        // name 规范化后再比较/存储: 统一小写, 避免把已小写标签改成大写变体
        if (label.getLabelName() != null) {
            String name = LabelNameUtils.normalize(label.getLabelName());
            if (name == null || name.isBlank()) {
                throw new BusinessException(ResultCode.VALIDATION_ERROR);
            }
            if (!name.equals(existing.getLabelName())) {
                // 改了要校验唯一性 (排除自己)
                Long count = baseMapper.selectCount(new LambdaQueryWrapper<ProcessLabel>()
                        .eq(ProcessLabel::getLabelName, name)
                        .ne(ProcessLabel::getId, id));
                if (count > 0) {
                    throw new BusinessException(ResultCode.PROCESS_LABEL_NAME_DUPLICATE);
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
        // 业务层级联 (无 FK, 由事务保证一致性): 先清两张关联表, 再删标签本身
        labelRelationMapper.deleteByLabelId(id);
        systemdLabelRelationMapper.deleteByLabelId(id);
        removeById(id);
    }

    @Override
    public long countUsage(String id) {
        getById(id);  // 校验存在, 不存在抛 PROCESS_LABEL_NOT_FOUND 供前端 404 提示
        // 标签定义共用: 使用量 = 进程纳管关联 + systemd 服务纳管关联
        return labelRelationMapper.countByLabelId(id) + systemdLabelRelationMapper.countByLabelId(id);
    }

    @Override
    public ProcessLabel getById(String id) {
        ProcessLabel label = getOne(new LambdaQueryWrapper<ProcessLabel>().eq(ProcessLabel::getId, id));
        if (label == null) throw new BusinessException(ResultCode.PROCESS_LABEL_NOT_FOUND);
        return label;
    }

    @Override
    public List<ProcessLabel> list() {
        // 字典序, 供前端下拉稳定展示
        return list(new LambdaQueryWrapper<ProcessLabel>().orderByAsc(ProcessLabel::getLabelName));
    }

    @Override
    public PageResult<ProcessLabel> page(PageQuery query, String keyword) {
        LambdaQueryWrapper<ProcessLabel> wrapper = new LambdaQueryWrapper<>();
        if (keyword != null && !keyword.isBlank()) {
            wrapper.like(ProcessLabel::getLabelName, keyword)
                    .or().like(ProcessLabel::getLabelDesc, keyword);
        }
        wrapper.orderByDesc(ProcessLabel::getUpdateTime);
        Page<ProcessLabel> page = page(query.toMybatisPage(), wrapper);
        return PageResult.of(page);
    }
}
