package cn.greensmartplanet.gsc.trade.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * Outbox 事件状态统计 VO — 各状态计数 + 待发送最老事件年龄
 * <p>
 * 运营接口与扫描任务告警共用：待发送最老事件年龄超过阈值说明扫描链路阻断，
 * 失败终态数量大于 0 说明有事件需人工重放。
 *
 * @author gsc
 */
@Data
@Builder
@Schema(description = "Outbox 事件状态统计")
public class OutboxStatsVO {

    @Schema(description = "待发送数量")
    private Long pendingCount;

    @Schema(description = "发送中数量（正常应接近 0）")
    private Long sendingCount;

    @Schema(description = "已发送数量")
    private Long sentCount;

    @Schema(description = "失败终态数量（需人工重放）")
    private Long failedCount;

    @Schema(description = "待发送事件中最早的创建时间")
    private LocalDateTime oldestPendingTime;

    @Schema(description = "待发送最老事件年龄（秒）")
    private Long oldestPendingSeconds;
}
