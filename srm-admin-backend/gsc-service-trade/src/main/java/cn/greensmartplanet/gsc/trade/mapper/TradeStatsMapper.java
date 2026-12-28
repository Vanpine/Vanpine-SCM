package cn.greensmartplanet.gsc.trade.mapper;

import cn.greensmartplanet.gsc.trade.projection.TradeDashboardStatsRow;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 工作台统计 Mapper — 询盘/合同计数（从旧单体 DashboardMapper 按表归属迁入）
 * <p>
 * ⚠️ 阶段 8.1：Dashboard BFF 拆分，平台域工作台经 Feign 聚合本域统计。
 * <p>
 * 2026-12-27：原来 10 项计数拆成 10 次独立 SELECT，跨地域连库时每次往返 37ms，
 * 本域一次工作台请求要 370ms。现合并为一次往返（实测 36ms）。
 * 各项 WHERE 条件与拆开时逐字一致，工作台数字不受影响。
 *
 * @author gsc
 */
@Mapper
public interface TradeStatsMapper {

    /**
     * 工作台询盘/合同计数：一次往返查齐 10 项。
     * <p>
     * 状态集合由 Service 层按枚举拼装后传入，避免在 XML 里硬编码状态字面量
     * （状态机改动时只需改枚举，不用同时改 Java 和 XML 两处）。
     *
     * @param tenantId                当前租户（同时用作买家/供应商视角的过滤键）
     * @param inquiryActive           进行中询盘状态（open + quoting，也用于「待报价」子查询）
     * @param inquiryQuoting          待比价询盘状态（quoting）
     * @param contractActive          进行中合同状态
     * @param contractPendingSupplier 待供应商确认合同状态
     * @param contractPendingConfirm  待我方确认合同状态
     * @return 10 项计数（无数据时为 0）
     */
    TradeDashboardStatsRow selectDashboardStats(
            @Param("tenantId") Long tenantId,
            @Param("inquiryActive") List<String> inquiryActive,
            @Param("inquiryQuoting") List<String> inquiryQuoting,
            @Param("contractActive") List<String> contractActive,
            @Param("contractPendingSupplier") List<String> contractPendingSupplier,
            @Param("contractPendingConfirm") List<String> contractPendingConfirm);

    /** 超管：平台合同总数（全租户） */
    long countAllContract();
}
