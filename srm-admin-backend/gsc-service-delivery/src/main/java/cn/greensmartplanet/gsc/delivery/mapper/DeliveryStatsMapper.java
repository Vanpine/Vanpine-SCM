package cn.greensmartplanet.gsc.delivery.mapper;

import cn.greensmartplanet.gsc.delivery.projection.DeliveryDashboardStatsRow;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 工作台统计 Mapper — 交付/超期计数（从旧单体 DashboardMapper 按表归属迁入）
 * <p>
 * ⚠️ 阶段 8.1：Dashboard BFF 拆分，平台域工作台经 Feign 聚合本域统计。
 * <p>
 * 2026-12-27：原来 6 项计数拆成 6 次独立 SELECT，跨地域连库时每次往返约 37ms，
 * 本域一次工作台请求要 220ms。现合并为一次往返（实测约 36ms）。
 * 各项 WHERE 条件与拆开时逐字一致，工作台数字不受影响。
 *
 * @author gsc
 */
@Mapper
public interface DeliveryStatsMapper {

    /**
     * 工作台交付/超期计数：一次往返查齐 6 项。
     * <p>
     * 状态集合由 Service 层按枚举拼装后传入，避免在 XML 硬编码状态字面量。
     *
     * @param tenantId   当前租户（同时用作买家/供应商视角的过滤键）
     * @param toReceive  采购方待收货状态（shipped）
     * @param toAccept   采购方待验收状态（received）
     * @param toShip     供应方待发货状态（pending_shipment + returned）
     * @param overdueDays 发货后/收货后超过该天数记为超期
     * @return 6 项计数（无数据时为 0）
     */
    DeliveryDashboardStatsRow selectDashboardStats(
            @Param("tenantId") Long tenantId,
            @Param("toReceive") List<String> toReceive,
            @Param("toAccept") List<String> toAccept,
            @Param("toShip") List<String> toShip,
            @Param("overdueDays") int overdueDays);
}
