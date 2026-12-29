package cn.greensmartplanet.gsc.trade.scheduler;

import cn.greensmartplanet.gsc.trade.service.OutboxDispatchService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Outbox 扫描调度器 — 每 5 秒扫描本地消息事务表并投递待发送事件
 * <p>
 * 多实例：{@code @Scheduled} 在每个实例各触发一次，但本任务不依赖 Redis 分布式锁——
 * 领取走数据库行级锁（FOR UPDATE SKIP LOCKED）并把记录置为发送中，
 * 并发扫描的实例各自领取不同的行，同一条事件只会被一个实例投递。
 * 这样 Redis 故障时 Outbox 仍能正常投递，不被锁的可用性拖累。
 * <p>
 * 固定延迟（fixedDelay）：本轮执行完再等 5 秒，不会出现同一实例两轮重叠。
 *
 * @author gsc
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OutboxScanScheduler {

    private final OutboxDispatchService outboxDispatchService;

    /** 每 5 秒扫描一轮待发送事件 */
    @Scheduled(fixedDelay = 5000)
    public void scanAndDispatch() {
        try {
            outboxDispatchService.dispatchOnce();
        } catch (Exception e) {
            // 调度线程不能因异常退出：记录错误，下一轮继续
            log.error("Outbox 扫描任务异常", e);
        }
    }
}
