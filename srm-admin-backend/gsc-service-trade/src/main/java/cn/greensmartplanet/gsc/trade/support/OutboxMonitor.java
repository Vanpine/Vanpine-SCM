package cn.greensmartplanet.gsc.trade.support;

import cn.greensmartplanet.gsc.common.constant.SystemConstants;
import cn.greensmartplanet.gsc.trade.service.OutboxEventService;
import cn.greensmartplanet.gsc.trade.vo.OutboxStatsVO;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Outbox 运行状态监控 — 指标暴露 + 积压/失败告警日志
 * <p>
 * 每轮扫描结束刷新一次状态统计（由 OutboxDispatchServiceImpl 调用），把结果缓存到
 * AtomicLong 并注册为 Micrometer Gauge，指标采集时不重复查库：
 * <ul>
 *   <li>gsc.outbox.events.pending —— 待发送事件数</li>
 *   <li>gsc.outbox.events.sending —— 发送中事件数</li>
 *   <li>gsc.outbox.events.failed —— 失败终态事件数（需人工重放）</li>
 *   <li>gsc.outbox.oldest.pending.seconds —— 待发送最老事件年龄（秒）</li>
 * </ul>
 * 告警判定：失败终态数 &gt; 0 或待发送最老事件年龄超过阈值时打 ERROR 日志，
 * 由日志/指标告警规则捕获。
 *
 * @author gsc
 */
@Slf4j
@Component
public class OutboxMonitor {

    /** 告警日志最小间隔（毫秒）：避免每 5 秒扫描一轮都刷同一条 ERROR 日志 */
    private static final long ALERT_INTERVAL_MILLIS = 60_000L;

    private final OutboxEventService outboxEventService;

    private final AtomicLong pendingCount = new AtomicLong();
    private final AtomicLong sendingCount = new AtomicLong();
    private final AtomicLong failedCount = new AtomicLong();
    private final AtomicLong oldestPendingSeconds = new AtomicLong();

    /** 上次打失败终态告警的时间戳（告警限频用，仅日志去重，不承载业务状态） */
    private long lastFailedAlertAt = 0L;
    /** 上次打积压告警的时间戳（告警限频用） */
    private long lastBacklogAlertAt = 0L;

    public OutboxMonitor(OutboxEventService outboxEventService, MeterRegistry meterRegistry) {
        this.outboxEventService = outboxEventService;
        // 注册 Gauge：采集时直接读缓存的 AtomicLong，不触发数据库查询
        Gauge.builder("gsc.outbox.events.pending", pendingCount, AtomicLong::get)
                .description("Outbox 待发送事件数").register(meterRegistry);
        Gauge.builder("gsc.outbox.events.sending", sendingCount, AtomicLong::get)
                .description("Outbox 发送中事件数").register(meterRegistry);
        Gauge.builder("gsc.outbox.events.failed", failedCount, AtomicLong::get)
                .description("Outbox 失败终态事件数（需人工重放）").register(meterRegistry);
        Gauge.builder("gsc.outbox.oldest.pending.seconds", oldestPendingSeconds, AtomicLong::get)
                .description("Outbox 待发送最老事件年龄（秒）").register(meterRegistry);
    }

    /**
     * 刷新状态统计并做告警判定
     * <p>
     * 统计查询失败只记 warn，不影响扫描投递主流程。
     */
    public void refresh() {
        try {
            // 1. 查询状态统计并更新缓存
            OutboxStatsVO stats = outboxEventService.stats();
            pendingCount.set(stats.getPendingCount() != null ? stats.getPendingCount() : 0L);
            sendingCount.set(stats.getSendingCount() != null ? stats.getSendingCount() : 0L);
            failedCount.set(stats.getFailedCount() != null ? stats.getFailedCount() : 0L);
            oldestPendingSeconds.set(stats.getOldestPendingSeconds() != null ? stats.getOldestPendingSeconds() : 0L);

            // 2. 告警（限频，最多每分钟一条）：失败终态事件需平台超管人工重放
            long now = System.currentTimeMillis();
            if (failedCount.get() > 0 && now - lastFailedAlertAt >= ALERT_INTERVAL_MILLIS) {
                lastFailedAlertAt = now;
                log.error("Outbox 存在失败终态事件，需平台超管人工重放: failedCount={}", failedCount.get());
            }
            // 3. 告警（限频）：待发送最老事件年龄超阈值说明扫描链路阻断（broker 不可用或调度异常）
            if (oldestPendingSeconds.get() > SystemConstants.OUTBOX_PENDING_ALERT_SECONDS
                    && now - lastBacklogAlertAt >= ALERT_INTERVAL_MILLIS) {
                lastBacklogAlertAt = now;
                log.error("Outbox 待发送事件积压超阈值: oldestPendingSeconds={}, threshold={}, pendingCount={}",
                        oldestPendingSeconds.get(), SystemConstants.OUTBOX_PENDING_ALERT_SECONDS, pendingCount.get());
            }
        } catch (Exception e) {
            // 监控刷新失败不能影响投递主流程
            log.warn("Outbox 状态刷新失败: {}", e.getMessage());
        }
    }
}
