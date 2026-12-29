package cn.greensmartplanet.gsc.trade.service.impl;

import cn.greensmartplanet.gsc.common.constant.SystemConstants;
import cn.greensmartplanet.gsc.common.event.ContractConfirmedPayload;
import cn.greensmartplanet.gsc.trade.entity.OutboxEvent;
import cn.greensmartplanet.gsc.trade.mq.producer.ContractConfirmedPublisher;
import cn.greensmartplanet.gsc.trade.service.OutboxDispatchService;
import cn.greensmartplanet.gsc.trade.service.OutboxEventService;
import cn.greensmartplanet.gsc.trade.support.OutboxMonitor;
import cn.greensmartplanet.gsc.trade.vo.OutboxDispatchResultVO;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Outbox 扫描投递服务实现
 * <p>
 * 每轮：回收卡死发送中 → 短事务领取一批 → 事务外逐条投递 → 成功标记已发送 / 失败按退避重排或进失败终态。
 * 投递失败时立即中断并释放剩余领取记录：broker 不可用时不必把整批事件都计一次失败
 * （每批都逐条等确认超时会拖长本轮耗时），下次轮询再试。
 *
 * @author gsc
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OutboxDispatchServiceImpl implements OutboxDispatchService {

    private final OutboxEventService outboxEventService;
    private final ContractConfirmedPublisher contractConfirmedPublisher;
    private final ObjectMapper objectMapper;
    private final OutboxMonitor outboxMonitor;

    /**
     * 执行一轮扫描投递
     */
    @Override
    public OutboxDispatchResultVO dispatchOnce() {
        try {
            // 1. 回收卡死的发送中事件（进程崩溃/发送阻塞导致状态卡在发送中，超过阈值按一次重试回收）
            int recovered = outboxEventService.recoverStuck();

            // 2. 短事务领取一批到期事件（FOR UPDATE SKIP LOCKED，多实例互不重复）
            List<OutboxEvent> events = outboxEventService.claimBatch(SystemConstants.OUTBOX_SCAN_BATCH_SIZE);
            if (events.isEmpty()) {
                // 无待发送事件：静默返回，避免每 5 秒刷一行空日志
                return OutboxDispatchResultVO.builder()
                        .recovered(recovered).claimed(0).sent(0).failed(0).released(0)
                        .build();
            }

            int sent = 0;
            int failed = 0;
            int released = 0;
            long roundStart = System.currentTimeMillis();
            // 3. 事务外逐条投递：messageId 用稳定 eventId，重试/重放不变
            for (int i = 0; i < events.size(); i++) {
                // 3a. 单轮时间预算：broker 变慢时避免一轮跑太久被卡死回收误判。
                //     本轮未尝试的记录已领取（发送中），直接释放回待发送，下一轮继续
                if (System.currentTimeMillis() - roundStart >= SystemConstants.OUTBOX_ROUND_TIME_BUDGET_MILLIS) {
                    List<Long> remaining = events.subList(i, events.size()).stream()
                            .map(OutboxEvent::getId).toList();
                    outboxEventService.releaseClaim(remaining);
                    released = remaining.size();
                    log.warn("Outbox 单轮达到时间预算，剩余事件释放到下一轮: released={}", released);
                    break;
                }
                OutboxEvent event = events.get(i);
                try {
                    dispatch(event);
                    // 3b. broker 已确认：置为已发送
                    outboxEventService.markSent(event.getId());
                    sent++;
                } catch (Exception e) {
                    // 3c. 发送失败：本条记录按退避重排/进失败终态，剩余未尝试的领取记录释放回待发送
                    outboxEventService.markFailed(event, errorMessage(e));
                    failed++;
                    List<Long> remaining = events.subList(i + 1, events.size()).stream()
                            .map(OutboxEvent::getId).toList();
                    outboxEventService.releaseClaim(remaining);
                    released = remaining.size();
                    log.error("Outbox 投递中断（broker 不可用或事件异常）: failedId={}, released={}",
                            event.getId(), released, e);
                    break;
                }
            }

            // 4. 汇总日志：本轮确实处理了事件才输出
            OutboxDispatchResultVO result = OutboxDispatchResultVO.builder()
                    .recovered(recovered)
                    .claimed(events.size())
                    .sent(sent)
                    .failed(failed)
                    .released(released)
                    .build();
            log.info("Outbox 扫描完成: recovered={}, claimed={}, sent={}, failed={}, released={}",
                    recovered, events.size(), sent, failed, released);
            return result;
        } finally {
            // 每轮结束刷新状态指标与告警（内部捕获异常，不影响投递主流程）
            outboxMonitor.refresh();
        }
    }

    /**
     * 投递单条事件：反序列化载荷 → 发送到合同确认交换机
     * <p>
     * 载荷反序列化失败按发送失败处理（进入重试并在超限后进失败终态，由运维排查），
     * 不静默丢弃。
     */
    private void dispatch(OutboxEvent event) throws Exception {
        // 1. 仅支持已知事件类型：未知类型说明事件写入逻辑或版本不一致，按失败处理便于发现
        if (!OutboxEvent.EVENT_TYPE_CONTRACT_SIGNED.equals(event.getEventType())) {
            throw new IllegalStateException("不支持的事件类型: " + event.getEventType());
        }
        // 2. 反序列化载荷（与写入端同一契约类，字段一致）
        ContractConfirmedPayload payload = objectMapper.readValue(
                event.getPayload(), ContractConfirmedPayload.class);
        // 3. 投递并等待 broker 确认（失败抛异常，由调用方决定重试）
        contractConfirmedPublisher.publish(event.getEventId(), payload);
    }

    /** 异常信息转可落库的失败原因：带异常类型便于排查 */
    private String errorMessage(Exception e) {
        String message = e.getMessage();
        return message != null ? e.getClass().getSimpleName() + ": " + message : e.getClass().getName();
    }
}
