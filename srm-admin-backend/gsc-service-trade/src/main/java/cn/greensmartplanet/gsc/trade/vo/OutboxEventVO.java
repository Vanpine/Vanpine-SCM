package cn.greensmartplanet.gsc.trade.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * Outbox 事件运维展示 VO
 * <p>
 * 供平台超管排查失败事件：展示状态、重试次数、失败原因与载荷，
 * 失败终态事件可经重放接口回到待发送队列。
 *
 * @author gsc
 */
@Data
@Builder
@Schema(description = "Outbox 消息事件")
public class OutboxEventVO {

    @Schema(description = "事件主键")
    private Long id;

    @Schema(description = "租户ID（合同事件为买方租户）")
    private Long tenantId;

    @Schema(description = "事件类型，如 CONTRACT_SIGNED")
    private String eventType;

    @Schema(description = "业务键，如 contract:{合同ID}")
    private String bizKey;

    @Schema(description = "聚合根ID（合同ID）")
    private Long aggregateId;

    @Schema(description = "事件唯一ID（= MQ messageId）")
    private String eventId;

    @Schema(description = "事件载荷（JSON）")
    private String payload;

    @Schema(description = "状态：0待发送 1发送中 2已发送 3失败终态")
    private Integer status;

    @Schema(description = "状态中文描述")
    private String statusDesc;

    @Schema(description = "已重试次数")
    private Integer retryCount;

    @Schema(description = "下次可发送时间")
    private LocalDateTime nextRetryTime;

    @Schema(description = "最后一次失败原因")
    private String lastError;

    @Schema(description = "发送成功时间")
    private LocalDateTime sentTime;

    @Schema(description = "创建人")
    private Long createBy;

    @Schema(description = "创建时间")
    private LocalDateTime createTime;

    @Schema(description = "更新时间")
    private LocalDateTime updateTime;
}
