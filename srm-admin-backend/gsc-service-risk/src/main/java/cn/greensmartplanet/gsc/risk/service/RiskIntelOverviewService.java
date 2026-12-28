package cn.greensmartplanet.gsc.risk.service;

import cn.greensmartplanet.gsc.api.risk.dto.RiskIntelOverviewDTO;

/**
 * 工作台地缘风险概览编排 —— KPI + 世界地图 + 类型分布 + 最新事件
 *
 * @author gsc
 */
public interface RiskIntelOverviewService {

    /**
     * 工作台概览
     *
     * @param hours 地图/类型分布/最新事件的窗口（小时）：24 / 168 / 720，非法值按 24 处理
     * @param top   最新事件条数，收敛到 [1, 50]，未传按 8
     */
    RiskIntelOverviewDTO overview(int hours, int top);
}
