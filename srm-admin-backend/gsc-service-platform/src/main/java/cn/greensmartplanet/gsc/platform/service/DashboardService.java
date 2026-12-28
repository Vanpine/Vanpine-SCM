package cn.greensmartplanet.gsc.platform.service;

import java.util.List;
import java.util.Map;

/**
 * 工作台服务接口 — 平台域 BFF
 * <p>
 * ⚠️ 阶段 8.1：Dashboard BFF 拆分。本域计数（租户/近期动态）本地查，
 * 询盘/合同计数经 TradeStatsClient、交付/超期计数经 DeliveryStatsClient 聚合；
 * 卡片的组装逻辑（label/跳转链接/双身份合并）全部在本域，与原单体行为一致。
 * <p>
 * 地缘风险概览经 RiskIntelClient 聚合 risk 域，全员可见（不区分角色）。
 *
 * @author gsc
 */
public interface DashboardService {

    /**
     * 工作台聚合：按角色分发 stats/todos/近期动态，双身份合并采购+供应两组指标
     *
     * @param tenantId  租户ID（超管传 null）
     * @param roles     当前登录用户的角色列表（来自 JWT 声明，<b>不接受前端传值</b>）；
     *                  由服务内部推导视角：SUPER_ADMIN / TENANT_ADMIN / BUYER / SUPPLIER / BOTH
     * @param riskHours 地缘风险地图窗口（小时）：24 / 168 / 720；null 按 24 处理
     * @return {stats, todos, recentActivities, riskIntel}
     */
    Map<String, Object> getDashboard(Long tenantId, List<String> roles, Integer riskHours);
}
