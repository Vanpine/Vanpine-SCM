package cn.greensmartplanet.gsc.trade.projection;

import lombok.Data;

/**
 * 工作台交易域统计投影 —— 一次往返查齐询盘/合同的全部计数
 * <p>
 * 为什么合成一条：这些计数原来分散在 10 次独立 SELECT 里，而开发/跨地域环境下
 * 每次往返要 37ms（实测），10 次就是 370ms —— 工作台慢的主因是「往返次数」，
 * 不是单条 SQL 本身慢。合并成一条带标量子查询的 SELECT 后只剩 1 次往返（实测 36ms）。
 * <p>
 * 字段名必须与 {@code TradeStatsMapper.xml} 里的别名完全一致。
 *
 * @author gsc
 */
@Data
public class TradeDashboardStatsRow {

    /** 采购方：进行中询盘（open + quoting） */
    private long inquiryActive;

    /** 采购方：待比价询盘（quoting） */
    private long inquiryQuoting;

    /** 采购方：进行中合同 */
    private long contractActiveBuyer;

    /** 采购方：待供应商确认合同 */
    private long contractPendingSupplierBuyer;

    /** 采购方：待我方确认合同 */
    private long contractPendingConfirmBuyer;

    /** 供应方：进行中合同 */
    private long contractActiveSupplier;

    /** 供应方：待供应商确认合同 */
    private long contractPendingSupplierSupplier;

    /** 供应方：待我方确认合同 */
    private long contractPendingConfirmSupplier;

    /** 供应方：待报价询盘（邀请已接受 + 报价期内 + 尚未提交有效报价） */
    private long pendingQuote;

    /** 供应方：已中标询盘数（按询盘去重） */
    private long awardBySupplier;
}
