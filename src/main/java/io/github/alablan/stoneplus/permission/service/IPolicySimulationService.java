package io.github.alablan.stoneplus.permission.service;

import io.github.alablan.stoneplus.permission.dto.SimulateRequest;
import io.github.alablan.stoneplus.permission.dto.SimulateResponse;

/**
 * 策略仿真 (SPEC_PERMISSION_SYSTEM §4/§5) — Phase 2 正向仿真;
 * 反查 (/effective) Phase 3.
 *
 * @author Yanglf
 */
public interface IPolicySimulationService {

    /**
     * 正向仿真: target(user/role) × permCode × scope(DRAFT/PUBLISHED) × ctxOverride.
     * <p>
     * DRAFT scope 用草稿 p 行 + PUBLISHED g 行现造一次性 Enforcer;
     * PUBLISHED scope 用运行中单例 Enforcer. 判定用 enforceEx 取解释.
     * 每次仿真写 SIMULATE 审计.
     */
    SimulateResponse simulate(SimulateRequest request);
}
