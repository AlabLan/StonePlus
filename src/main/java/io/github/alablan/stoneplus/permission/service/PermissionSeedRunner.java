package io.github.alablan.stoneplus.permission.service;

import io.github.alablan.stoneplus.permission.config.CasbinEnforcerHolder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * 启动期播种 Runner (SPEC_PERMISSION_SYSTEM §7).
 * <p>
 * {@code @Profile("!test")}: test profile 由各 IT 显式播种 (直接调
 * {@link IPermissionSeedService#seedAll()}), 现有 test profile 关鉴权的全局约定不被打破.
 * 播种完成后触发一次 Enforcer reload, 让启动加载的 PUBLISHED 集含本次播种行.
 *
 * @author Yanglf
 */
@Slf4j
@Component
@Profile("!test")
@Order(10) // 在 CatalogValidator(@Order 0) 之后: 先校验目录, 再播种
@RequiredArgsConstructor
public class PermissionSeedRunner implements ApplicationRunner {

    private final IPermissionSeedService seedService;
    private final CasbinEnforcerHolder enforcerHolder;

    @Override
    public void run(ApplicationArguments args) {
        seedService.seedAll();
        enforcerHolder.reload();
        log.info("[permission] 种子落库完成 (内置角色/继承链/37 点 p/存量用户 g), enforcer 已重载");
    }
}
