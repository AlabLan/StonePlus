package io.github.alablan.stoneplus.workbench.service;

import io.github.alablan.stoneplus.workbench.dto.WorkbenchOverviewVO;

/**
 * 工作台聚合统计服务 (全平台总体统计, 首页四块面板数据源).
 *
 * @author Yanglf
 */
public interface IWorkbenchService {

    /**
     * 聚合主机 / SSH账号 / 服务 / 任务四域总体统计.
     * <p>
     * 单次请求返回全部面板数据 (前端一次拉取, 不拆多个接口);
     * 纯读聚合, 无事务.
     */
    WorkbenchOverviewVO getOverview();
}
