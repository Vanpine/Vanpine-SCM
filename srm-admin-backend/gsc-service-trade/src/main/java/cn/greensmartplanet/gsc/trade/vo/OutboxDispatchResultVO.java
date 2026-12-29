package cn.greensmartplanet.gsc.trade.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;

/**
 * Outbox 单轮扫描投递结果 — 调度日志与告警判定用
 *
 * @author gsc
 */
@Data
@Builder
@Schema(description = "Outbox 单轮扫描投递结果")
public class OutboxDispatchResultVO {

    @Schema(description = "本轮回收的卡死发送中事件数")
    private Integer recovered;

    @Schema(description = "本轮领取的事件数")
    private Integer claimed;

    @Schema(description = "本轮发送成功数")
    private Integer sent;

    @Schema(description = "本轮发送失败数")
    private Integer failed;

    @Schema(description = "本轮因中断释放回待发送的事件数")
    private Integer released;
}
