package cn.greensmartplanet.gsc.trade.scheduler;

import cn.greensmartplanet.gsc.trade.service.OutboxEventService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Outbox 已发送事件清理调度器 — 每天凌晨 3:30 清理超期已发送事件
 * <p>
 * 仅清理「已发送」且超过保留天数的记录（分批物理删除，避免表无限增长）；
 * 失败终态事件永久保留，等待人工重放或处理。
 * 多实例安全：DELETE 按主键范围分批删除，并发实例各自删不同行，重复执行无副作用，无需分布式锁。
 *
 * @author gsc
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OutboxCleanupScheduler {

    private final OutboxEventService outboxEventService;

    /** 每天凌晨 3:30 清理超期已发送事件 */
    @Scheduled(cron = "0 30 3 * * *")
    public void cleanupSentEvents() {
        try {
            int deleted = outboxEventService.cleanupSent();
            if (deleted > 0) {
                log.info("Outbox 清理任务完成: deleted={}", deleted);
            }
        } catch (Exception e) {
            // 调度线程不能因异常退出：记录错误，次日继续
            log.error("Outbox 清理任务异常", e);
        }
    }
}
