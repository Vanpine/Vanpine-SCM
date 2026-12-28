package cn.greensmartplanet.gsc.delivery.projection;

import lombok.Data;

/**
 * 工作台交付域统计投影 —— 一次往返查齐 6 项交付/超期计数
 * <p>
 * 为什么合并：原来 6 项计数是 6 次独立 SELECT，跨地域连库时每次往返约 37ms，
 * 光本域就要 220ms。合并成一条带标量子查询的 SELECT 后只剩 1 次往返。
 * <p>
 * 字段名必须与 {@code DeliveryStatsMapper.xml} 里的别名完全一致。
 *
 * @author gsc
 */
@Data
public class DeliveryDashboardStatsRow {

    /** 采购方：待收货（shipped） */
    private long deliveryBuyerToReceive;

    /** 采购方：待验收（received） */
    private long deliveryBuyerToAccept;

    /** 供应方：待发货（pending_shipment / returned） */
    private long deliverySupplierToShip;

    /** 供应方：超期未发货（过约定交期仍待发货） */
    private long overdueUnshipped;

    /** 采购方：超期未收货（发货后超 N 天仍未收货） */
    private long overdueUnreceived;

    /** 采购方：超期未验收（收货后超 N 天仍未验收） */
    private long overdueUnaccepted;
}
