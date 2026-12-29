package cn.greensmartplanet.gsc.trade.projection;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * Outbox 事件状态统计行 — 各状态计数 + 待发送最老事件创建时间
 * <p>
 * 对应 Mapper 聚合查询别名（驼峰直接映射）：
 * pendingCount / sendingCount / sentCount / failedCount / oldestPendingTime。
 * 运营接口与扫描任务告警共用：待发送最老事件年龄超阈值说明扫描链路异常。
 *
 * @author gsc
 */
@Data
public class OutboxStatsRow {

    /** 待发送数量 */
    private Long pendingCount;

    /** 发送中数量（正常应接近 0） */
    private Long sendingCount;

    /** 已发送数量 */
    private Long sentCount;

    /** 失败终态数量（需人工介入） */
    private Long failedCount;

    /** 待发送事件中最早的创建时间（无待发送时为 null） */
    private LocalDateTime oldestPendingTime;

    /** 待发送最老事件的年龄（秒，无待发送时为 null）—— 告警判定依据 */
    private Long oldestPendingSeconds;
}
