package io.github.alablan.stoneplus.host.ops.checkssh;

import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.host.ops.AbstractAccountTargetResolver;
import io.github.alablan.stoneplus.host.service.IHostAccountService;
import io.github.alablan.stoneplus.host.service.IHostService;
import org.springframework.stereotype.Component;

/**
 * checkSsh 目标解析 - 继承 {@link AbstractAccountTargetResolver} 公共三态逻辑.
 *
 * @author Yanglf
 */
@Component
public class AccountCheckTargetResolver extends AbstractAccountTargetResolver<CheckSshConfig> {

    public AccountCheckTargetResolver(IHostService hostService, IHostAccountService accountService) {
        super(hostService, accountService);
    }

    @Override
    protected String opName() {
        return "checkSsh";
    }

    @Override
    protected HostStatus defaultStatusFilter() {
        // 当前三态逻辑已统一, 此方法仅作占位, Resolver 不再调用.
        return null;
    }
}
