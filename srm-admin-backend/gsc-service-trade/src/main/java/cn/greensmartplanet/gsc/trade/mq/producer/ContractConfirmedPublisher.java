package cn.greensmartplanet.gsc.trade.mq.producer;

import cn.greensmartplanet.gsc.common.event.ContractConfirmedPayload;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/**
 * 合同确认发布器 — 由 Outbox 扫描任务调用，把合同已签署事件投递到 gsc-contract-confirmed
 * <p>
 * 与旧实现的关键差异：发送失败必须抛异常给调用方（Outbox 扫描任务），由它按退避重试或进入失败终态；
 * 不能再 catch 后只打日志，否则事件会静默丢失。
 * <p>
 * 发送确认：等待 broker 的 publisher confirm（ack=true 才算成功）+ 检查 mandatory 退回
 * （消息到了交换机但没有队列接收时，broker 会退回消息，此时 confirm 仍是 ack，必须额外判定）。
 * messageId 使用 Outbox 的稳定 eventId，重试/重放时不变，消费端据此幂等。
 *
 * @author gsc
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ContractConfirmedPublisher {

    /** 合同确认交换机（delivery 域 RabbitMqConfig 声明同名交换机/队列） */
    public static final String EXCHANGE = "gsc-contract-confirmed";
    /** 路由键：固定合同路由，消费队列按此绑定 */
    public static final String ROUTING_KEY = "contract";

    /** 等待 broker 发送确认的超时（秒）：超时视为本次发送失败，由 Outbox 退避重试 */
    private static final long CONFIRM_TIMEOUT_SECONDS = 3L;

    private final RabbitTemplate rabbitTemplate;

    /**
     * 投递合同确认事件（阻塞等待 broker 确认）
     *
     * @param messageId 消息ID（Outbox 稳定 eventId，重试不变）
     * @param payload   合同确认载荷
     * @throws IllegalStateException 发送异常、broker 未确认、消息未路由到队列或等待被中断
     */
    public void publish(String messageId, ContractConfirmedPayload payload) {
        // 1. CorrelationData 以 messageId 关联本次发送，用于接收 broker confirm / return 结果
        CorrelationData correlationData = new CorrelationData(messageId);
        // 2. 贴 messageId + 持久化消息（broker 重启不丢）
        MessagePostProcessor postProcessor = msg -> {
            msg.getMessageProperties().setMessageId(messageId);
            msg.getMessageProperties().setDeliveryMode(MessageDeliveryMode.PERSISTENT);
            return msg;
        };
        try {
            // 3. 发送并等待 broker 确认（publisher-confirm-type: correlated 已由 yml 配置）
            rabbitTemplate.convertAndSend(EXCHANGE, ROUTING_KEY, payload, postProcessor, correlationData);
            CorrelationData.Confirm confirm = correlationData.getFuture()
                    .get(CONFIRM_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            // 3a. 未确认（交换机不存在/落盘失败等）→ 抛出交由 Outbox 重试
            if (!confirm.isAck()) {
                throw new IllegalStateException("broker 未确认消息: " + confirm.getReason());
            }
            // 3b. 消息被退回（交换机存在但无队列绑定）→ 同样视为发送失败，不能标记已发送
            ReturnedMessage returned = correlationData.getReturned();
            if (returned != null) {
                throw new IllegalStateException("消息未路由到队列: replyCode=" + returned.getReplyCode()
                        + ", replyText=" + returned.getReplyText());
            }
        } catch (InterruptedException e) {
            // 恢复中断标记，交由 Outbox 按失败重试
            Thread.currentThread().interrupt();
            throw new IllegalStateException("等待 broker 确认被中断", e);
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("发送合同确认事件失败: " + e.getMessage(), e);
        }
    }
}
