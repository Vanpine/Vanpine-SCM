package cn.greensmartplanet.gsc.trade.scheduler;

import cn.greensmartplanet.gsc.trade.service.OutboxDispatchService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.Mockito.when;

/**
 * Outbox 扫描调度：单轮异常不能打断调度线程（下一轮继续）
 *
 * @author gsc
 */
@ExtendWith(MockitoExtension.class)
class OutboxScanSchedulerTest {

    @Mock
    private OutboxDispatchService outboxDispatchService;

    @InjectMocks
    private OutboxScanScheduler scheduler;

    @Test
    @DisplayName("扫描抛异常：调度器捕获不外抛")
    void scanAndDispatch_exceptionSwallowed() {
        when(outboxDispatchService.dispatchOnce()).thenThrow(new RuntimeException("db down"));

        assertDoesNotThrow(() -> scheduler.scanAndDispatch());
    }
}
