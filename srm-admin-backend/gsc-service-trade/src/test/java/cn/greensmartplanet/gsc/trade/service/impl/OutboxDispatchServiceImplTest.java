package cn.greensmartplanet.gsc.trade.service.impl;

import cn.greensmartplanet.gsc.common.constant.SystemConstants;
import cn.greensmartplanet.gsc.common.event.ContractConfirmedPayload;
import cn.greensmartplanet.gsc.trade.entity.OutboxEvent;
import cn.greensmartplanet.gsc.trade.mq.producer.ContractConfirmedPublisher;
import cn.greensmartplanet.gsc.trade.service.OutboxEventService;
import cn.greensmartplanet.gsc.trade.support.OutboxMonitor;
import cn.greensmartplanet.gsc.trade.vo.OutboxDispatchResultVO;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Outbox 扫描投递：成功标记、失败退避、中断释放、空批、未知事件类型
 *
 * @author gsc
 */
@ExtendWith(MockitoExtension.class)
class OutboxDispatchServiceImplTest {

    @Mock
    private OutboxEventService outboxEventService;
    @Mock
    private ContractConfirmedPublisher publisher;
    @Mock
    private OutboxMonitor outboxMonitor;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
    private OutboxDispatchServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new OutboxDispatchServiceImpl(outboxEventService, publisher, objectMapper, outboxMonitor);
    }

    /** 构造一条合同签署事件（合法 JSON 载荷） */
    private OutboxEvent signedEvent(long id) throws Exception {
        String payload = objectMapper.writeValueAsString(new ContractConfirmedPayload(
                100L, 5L, 10, new BigDecimal("100.00"), "CNY", "FOB", "上海",
                LocalDate.of(2027, 1, 1), 11L, 22L, 77L));
        return OutboxEvent.builder()
                .id(id)
                .eventType(OutboxEvent.EVENT_TYPE_CONTRACT_SIGNED)
                .bizKey("contract:100")
                .eventId("contract-signed:100")
                .payload(payload)
                .retryCount(0)
                .build();
    }

    @Test
    @DisplayName("全部发送成功：逐条标记已发送，messageId 用稳定 eventId")
    void dispatchOnce_allSent() throws Exception {
        OutboxEvent e1 = signedEvent(1L);
        OutboxEvent e2 = signedEvent(2L);
        when(outboxEventService.recoverStuck()).thenReturn(0);
        when(outboxEventService.claimBatch(SystemConstants.OUTBOX_SCAN_BATCH_SIZE)).thenReturn(List.of(e1, e2));

        OutboxDispatchResultVO result = service.dispatchOnce();

        assertEquals(2, result.getClaimed());
        assertEquals(2, result.getSent());
        assertEquals(0, result.getFailed());
        verify(publisher, times(2)).publish(eq("contract-signed:100"), any(ContractConfirmedPayload.class));
        verify(outboxEventService).markSent(1L);
        verify(outboxEventService).markSent(2L);
        verify(outboxEventService, never()).markFailed(any(), any());
        verify(outboxEventService, never()).releaseClaim(any());
        verify(outboxMonitor).refresh();
    }

    @Test
    @DisplayName("首条失败立即中断：本条记失败，剩余领取记录释放回待发送（不计重试）")
    void dispatchOnce_firstFails_releasesRemaining() throws Exception {
        OutboxEvent e1 = signedEvent(1L);
        OutboxEvent e2 = signedEvent(2L);
        OutboxEvent e3 = signedEvent(3L);
        when(outboxEventService.recoverStuck()).thenReturn(0);
        when(outboxEventService.claimBatch(SystemConstants.OUTBOX_SCAN_BATCH_SIZE)).thenReturn(List.of(e1, e2, e3));
        doThrow(new IllegalStateException("broker down")).when(publisher)
                .publish(eq("contract-signed:100"), any(ContractConfirmedPayload.class));

        OutboxDispatchResultVO result = service.dispatchOnce();

        assertEquals(1, result.getFailed());
        assertEquals(2, result.getReleased());
        verify(outboxEventService).markFailed(eq(e1), contains("broker down"));
        verify(outboxEventService).releaseClaim(List.of(2L, 3L));
        verify(outboxEventService, never()).markSent(anyLong());
        verify(publisher, times(1)).publish(anyString(), any());
        verify(outboxMonitor).refresh();
    }

    @Test
    @DisplayName("无待发送事件：不投递、不更新状态，但刷新监控")
    void dispatchOnce_emptyClaim() {
        when(outboxEventService.recoverStuck()).thenReturn(0);
        when(outboxEventService.claimBatch(SystemConstants.OUTBOX_SCAN_BATCH_SIZE)).thenReturn(List.of());

        OutboxDispatchResultVO result = service.dispatchOnce();

        assertEquals(0, result.getClaimed());
        verify(publisher, never()).publish(anyString(), any());
        verify(outboxEventService, never()).markSent(anyLong());
        verify(outboxMonitor).refresh();
    }

    @Test
    @DisplayName("未知事件类型：按失败处理，不静默丢弃")
    void dispatchOnce_unknownEventType_marksFailed() {
        OutboxEvent bad = OutboxEvent.builder()
                .id(9L).eventType("UNKNOWN").bizKey("x").eventId("e").payload("{}").retryCount(0).build();
        when(outboxEventService.recoverStuck()).thenReturn(0);
        when(outboxEventService.claimBatch(SystemConstants.OUTBOX_SCAN_BATCH_SIZE)).thenReturn(List.of(bad));

        OutboxDispatchResultVO result = service.dispatchOnce();

        assertEquals(1, result.getFailed());
        verify(outboxEventService).markFailed(eq(bad), contains("不支持的事件类型"));
        verify(publisher, never()).publish(anyString(), any());
    }

    @Test
    @DisplayName("卡死回收数量体现在本轮结果中")
    void dispatchOnce_reportsRecoveredCount() {
        when(outboxEventService.recoverStuck()).thenReturn(2);
        when(outboxEventService.claimBatch(SystemConstants.OUTBOX_SCAN_BATCH_SIZE)).thenReturn(List.of());

        OutboxDispatchResultVO result = service.dispatchOnce();

        assertEquals(2, result.getRecovered());
    }
}
