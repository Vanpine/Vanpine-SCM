package cn.greensmartplanet.gsc.trade.support;

import cn.greensmartplanet.gsc.trade.service.OutboxEventService;
import cn.greensmartplanet.gsc.trade.vo.OutboxStatsVO;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.when;

/**
 * Outbox 监控：刷新后 Gauge 反映各状态计数；统计查询失败不抛（不影响投递）
 *
 * @author gsc
 */
@ExtendWith(MockitoExtension.class)
class OutboxMonitorTest {

    @Mock
    private OutboxEventService outboxEventService;

    private SimpleMeterRegistry registry;
    private OutboxMonitor monitor;

    @BeforeEach
    void setUp() {
        registry = new SimpleMeterRegistry();
        monitor = new OutboxMonitor(outboxEventService, registry);
    }

    @Test
    @DisplayName("刷新统计：四个 Gauge 反映最新计数与最老待发送年龄")
    void refresh_updatesGauges() {
        OutboxStatsVO stats = OutboxStatsVO.builder()
                .pendingCount(3L).sendingCount(1L).failedCount(2L).oldestPendingSeconds(120L)
                .build();
        when(outboxEventService.stats()).thenReturn(stats);

        monitor.refresh();

        assertEquals(3.0, registry.get("gsc.outbox.events.pending").gauge().value());
        assertEquals(1.0, registry.get("gsc.outbox.events.sending").gauge().value());
        assertEquals(2.0, registry.get("gsc.outbox.events.failed").gauge().value());
        assertEquals(120.0, registry.get("gsc.outbox.oldest.pending.seconds").gauge().value());
    }

    @Test
    @DisplayName("统计查询异常：吞掉只记 warn，不阻断扫描投递")
    void refresh_statsThrows_doesNotPropagate() {
        when(outboxEventService.stats()).thenThrow(new RuntimeException("db down"));

        assertDoesNotThrow(() -> monitor.refresh());
    }
}
