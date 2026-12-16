package io.github.alablan.stoneplus.it;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.host.entity.AccountLabel;
import io.github.alablan.stoneplus.host.entity.AccountLabelRelation;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.service.IAccountLabelService;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link io.github.alablan.stoneplus.host.service.impl.AccountLabelServiceImpl} IT.
 * <p>
 * 镜像 {@link HostLabelServiceIT}: 重名 unique 冲突, 删 label 级联清 relation, update 部分更新.
 *
 * @author Yanglf
 */
class AccountLabelServiceIT extends IntegrationTestBase {

    @Autowired
    private IAccountLabelService accountLabelService;

    @Test
    @DisplayName("create: 重名 -> BusinessException(ACCOUNT_LABEL_NAME_DUPLICATE)")
    void createDuplicate() {
        AccountLabel a = new AccountLabel();
        a.setLabelName("prod");
        accountLabelService.create(a);

        AccountLabel b = new AccountLabel();
        b.setLabelName("prod");
        assertThatThrownBy(() -> accountLabelService.create(b))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("账号标签名称已存在");
    }

    @Test
    @DisplayName("delete: 级联清 account_label_relation")
    void deleteCascadesRelations() {
        AccountLabel label = new AccountLabel();
        label.setLabelName("temp");
        label = accountLabelService.create(label);

        HostAccount acc = createAccount("172.20.0.1", "u", AccountType.ROOT);
        AccountLabelRelation rel = new AccountLabelRelation();
        rel.setId(String.valueOf(IdWorker.getId()));
        rel.setAccountId(acc.getId());
        rel.setLabelId(label.getId());
        accountLabelRelationMapper.insert(rel);

        // 删 label
        accountLabelService.delete(label.getId());

        // label 自身被删
        assertThat(accountLabelMapper.selectById(label.getId())).isNull();
        // relation 也被清掉
        Long relCount = accountLabelRelationMapper.selectCount(
                new LambdaQueryWrapper<AccountLabelRelation>()
                        .eq(AccountLabelRelation::getLabelId, label.getId()));
        assertThat(relCount).isEqualTo(0L);
    }

    @Test
    @DisplayName("update: 改名时排除自己")
    void updateExcludeSelf() {
        AccountLabel a = new AccountLabel();
        a.setLabelName("a");
        a = accountLabelService.create(a);

        // 改名为同名 (自己) — 应该 OK
        AccountLabel update = new AccountLabel();
        update.setLabelName("a");
        AccountLabel after = accountLabelService.update(a.getId(), update);
        assertThat(after.getLabelName()).isEqualTo("a");
    }

    @Test
    @DisplayName("update: 改名为其他 label 的名字 -> 冲突")
    void updateToDuplicateName() {
        accountLabelService.create(new AccountLabel() {{ setLabelName("aaa"); }});
        AccountLabel b = accountLabelService.create(new AccountLabel() {{ setLabelName("bbb"); }});

        AccountLabel update = new AccountLabel();
        update.setLabelName("aaa");
        assertThatThrownBy(() -> accountLabelService.update(b.getId(), update))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("账号标签名称已存在");
    }

    @Test
    @DisplayName("countUsage: 返回被多少个 account 引用")
    void countUsage() {
        AccountLabel label = new AccountLabel();
        label.setLabelName("counter");
        label = accountLabelService.create(label);

        HostAccount a1 = createAccount("172.20.0.20", "u1", AccountType.ROOT);
        HostAccount a2 = createAccount("172.20.0.21", "u2", AccountType.ROOT);

        for (HostAccount a : new HostAccount[]{a1, a2}) {
            AccountLabelRelation r = new AccountLabelRelation();
            r.setId(String.valueOf(IdWorker.getId()));
            r.setAccountId(a.getId());
            r.setLabelId(label.getId());
            accountLabelRelationMapper.insert(r);
        }

        assertThat(accountLabelService.countUsage(label.getId())).isEqualTo(2L);
    }

    @Test
    @DisplayName("countUsage: 无引用时返回 0")
    void countUsageZero() {
        AccountLabel label = new AccountLabel();
        label.setLabelName("lonely");
        label = accountLabelService.create(label);

        assertThat(accountLabelService.countUsage(label.getId())).isEqualTo(0L);
    }

    @Test
    @DisplayName("countUsage: 不存在的 labelId -> ACCOUNT_LABEL_NOT_FOUND")
    void countUsageNotFound() {
        assertThatThrownBy(() -> accountLabelService.countUsage("nonexistent-id"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("账号标签不存在");
    }
}
