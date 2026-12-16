package io.github.alablan.stoneplus.it;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostLabel;
import io.github.alablan.stoneplus.host.entity.HostLabelRelation;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link io.github.alablan.stoneplus.host.service.impl.HostLabelServiceImpl} IT.
 * <p>
 * 重点: 重名 unique 冲突, 删 label 级联清 relation, update 部分更新.
 *
 * @author Yanglf
 */
class HostLabelServiceIT extends IntegrationTestBase {

    @Test
    @DisplayName("create: 重名 -> BusinessException(HOST_LABEL_NAME_DUPLICATE)")
    void createDuplicate() {
        HostLabel a = new HostLabel();
        a.setLabelName("prod");
        labelService.create(a);

        HostLabel b = new HostLabel();
        b.setLabelName("prod");
        assertThatThrownBy(() -> labelService.create(b))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("标签名称已存在");
    }

    @Test
    @DisplayName("delete: 级联清 host_label_relation")
    void deleteCascadesRelations() {
        HostLabel label = new HostLabel();
        label.setLabelName("temp");
        label = labelService.create(label);

        Host host = createHost("172.20.0.1");
        HostLabelRelation rel = new HostLabelRelation();
        rel.setId(String.valueOf(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId()));
        rel.setHostId(host.getId());
        rel.setLabelId(label.getId());
        labelRelationMapper.insert(rel);

        // 删 label
        labelService.delete(label.getId());

        // label 自身被删
        assertThat(labelMapper.selectById(label.getId())).isNull();
        // relation 也被清掉
        Long relCount = labelRelationMapper.selectCount(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<HostLabelRelation>()
                        .eq(HostLabelRelation::getLabelId, label.getId()));
        assertThat(relCount).isEqualTo(0L);
    }

    @Test
    @DisplayName("update: 改名时排除自己")
    void updateExcludeSelf() {
        HostLabel a = new HostLabel();
        a.setLabelName("a");
        a = labelService.create(a);

        // 改名为同名 (自己) — 应该 OK
        HostLabel update = new HostLabel();
        update.setLabelName("a");
        HostLabel after = labelService.update(a.getId(), update);
        assertThat(after.getLabelName()).isEqualTo("a");
    }

    @Test
    @DisplayName("update: 改名为其他 label 的名字 -> 冲突")
    void updateToDuplicateName() {
        labelService.create(new HostLabel() {{ setLabelName("aaa"); }});
        HostLabel b = labelService.create(new HostLabel() {{ setLabelName("bbb"); }});

        HostLabel update = new HostLabel();
        update.setLabelName("aaa");
        assertThatThrownBy(() -> labelService.update(b.getId(), update))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("标签名称已存在");
    }

    @Test
    @DisplayName("countUsage: 返回被多少台 host 引用")
    void countUsage() {
        HostLabel label = new HostLabel();
        label.setLabelName("counter");
        label = labelService.create(label);

        Host h1 = createHost("172.20.0.10");
        Host h2 = createHost("172.20.0.11");
        Host h3 = createHost("172.20.0.12");

        for (Host h : new Host[]{h1, h2, h3}) {
            HostLabelRelation r = new HostLabelRelation();
            r.setId(String.valueOf(IdWorker.getId()));
            r.setHostId(h.getId());
            r.setLabelId(label.getId());
            labelRelationMapper.insert(r);
        }

        assertThat(labelService.countUsage(label.getId())).isEqualTo(3L);
    }

    @Test
    @DisplayName("countUsage: 无引用时返回 0")
    void countUsageZero() {
        HostLabel label = new HostLabel();
        label.setLabelName("lonely");
        label = labelService.create(label);

        assertThat(labelService.countUsage(label.getId())).isEqualTo(0L);
    }

    @Test
    @DisplayName("countUsage: 不存在的 labelId -> HOST_LABEL_NOT_FOUND")
    void countUsageNotFound() {
        assertThatThrownBy(() -> labelService.countUsage("nonexistent-id"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("主机标签不存在");
    }
}
