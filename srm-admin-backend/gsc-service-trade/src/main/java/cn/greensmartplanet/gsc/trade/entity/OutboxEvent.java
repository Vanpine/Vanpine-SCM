package cn.greensmartplanet.gsc.trade.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 本地消息事务表（Outbox）实体
 * <p>
 * 业务事务（合同签署）内同库写入待发送事件，定时任务扫描并投递 MQ，
 * 解决「事务提交成功但消息丢失」的双写不一致问题。
 * 状态机：0 待发送 → 1 发送中 → 2 已发送；发送失败按退避回到 0，超过最大次数进 3 失败终态。
 *
 * @author gsc
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("outbox_event")
public class OutboxEvent {

    /** 待发送：可被扫描任务领取 */
    public static final int STATUS_PENDING = 0;
    /** 发送中：已被某个扫描任务领取，正在投递 MQ */
    public static final int STATUS_SENDING = 1;
    /** 已发送：broker 已确认接收 */
    public static final int STATUS_SENT = 2;
    /** 失败终态：超过最大重试次数，等待平台超管人工重放 */
    public static final int STATUS_FAILED = 3;

    /** 事件类型：合同已签署（交付域消费生成首批交付单） */
    public static final String EVENT_TYPE_CONTRACT_SIGNED = "CONTRACT_SIGNED";
    /** 合同事件的业务键前缀：contract:{合同ID} */
    public static final String CONTRACT_BIZ_KEY_PREFIX = "contract:";
    /** 合同事件的稳定事件ID前缀：contract-signed:{合同ID} */
    public static final String CONTRACT_EVENT_ID_PREFIX = "contract-signed:";

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    /** 租户ID（合同事件取买方租户） */
    private Long tenantId;

    /** 事件类型，如 CONTRACT_SIGNED */
    private String eventType;

    /** 业务键，如 contract:{合同ID} */
    private String bizKey;

    /** 聚合根ID（合同ID） */
    private Long aggregateId;

    /** 事件唯一ID = MQ messageId（重试不变） */
    private String eventId;

    /** 事件载荷（JSON 字符串） */
    private String payload;

    /** 状态：0待发送 1发送中 2已发送 3失败终态 */
    private Integer status;

    /** 已重试次数 */
    private Integer retryCount;

    /** 下次可发送时间 */
    private LocalDateTime nextRetryTime;

    /** 最后一次失败原因（截断） */
    private String lastError;

    /** 发送成功时间 */
    private LocalDateTime sentTime;

    /** 创建人（触发签署的用户） */
    private Long createBy;

    /** 创建时间 */
    private LocalDateTime createTime;

    /** 更新时间 */
    private LocalDateTime updateTime;

    /** 逻辑删除 */
    private Integer isDeleted;
}
