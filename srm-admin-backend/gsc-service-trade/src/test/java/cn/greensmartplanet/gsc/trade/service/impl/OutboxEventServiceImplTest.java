package cn.greensmartplanet.gsc.trade.service.impl;

import cn.greensmartplanet.gsc.common.constant.SystemConstants;
import cn.greensmartplanet.gsc.common.enums.ContractStatus;
import cn.greensmartplanet.gsc.common.exception.BizException;
import cn.greensmartplanet.gsc.common.result.PageResult;
import cn.greensmartplanet.gsc.trade.entity.Contract;
import cn.greensmartplanet.gsc.trade.entity.OutboxEvent;
import cn.greensmartplanet.gsc.trade.mapper.OutboxEventMapper;
import cn.greensmartplanet.gsc.trade.projection.OutboxStatsRow;
import cn.greensmartplanet.gsc.trade.vo.OutboxEventVO;
import cn.greensmartplanet.gsc.trade.vo.OutboxStatsVO;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Outbox 事件写入 / 领取 / 失败退避 / 重放 / 统计 / 清理 的单元测试
 *
 * @author gsc
 */
@ExtendWith(MockitoExtension.class)
class OutboxEventServiceImplTest {

    @Mock
    private OutboxEventMapper outboxEventMapper;

    private OutboxEventServiceImpl service;

    @BeforeEach
    void setUp() {
        // 真实 ObjectMapper（注册 JavaTimeModule + 关闭时间戳输出，与 Spring Boot 默认配置一致）
        ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules()
                .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        service = new OutboxEventServiceImpl(outboxEventMapper, objectMapper);
    }

    // ==================== 事件写入 ====================

    @Test
    @DisplayName("签署事件写入：字段完整性 + 稳定 eventId + 待发送状态")
    void recordContractSigned_signedContract_insertsPendingEvent() {
        Contract contract = Contract.builder()
                .id(100L)
                .inquiryId(5L)
                .quantity(10)
                .amount(new BigDecimal("100.00"))
                .currency(null) // 币种缺省补 CNY
                .deliveryTerms("FOB")
                .deliveryPlace("上海")
                .deliveryDate(LocalDate.of(2027, 1, 1))
                .buyerTenantId(11L)
                .supplierTenantId(22L)
                .createBy(77L)
                .status(ContractStatus.SIGNED.getCode())
                .build();
        when(outboxEventMapper.insertOutbox(any(OutboxEvent.class))).thenReturn(1);

        service.recordContractSigned(contract, 99L);

        ArgumentCaptor<OutboxEvent> captor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxEventMapper).insertOutbox(captor.capture());
        OutboxEvent event = captor.getValue();
        assertEquals(OutboxEvent.EVENT_TYPE_CONTRACT_SIGNED, event.getEventType());
        assertEquals("contract:100", event.getBizKey());
        assertEquals("contract-signed:100", event.getEventId());
        assertEquals(100L, event.getAggregateId());
        assertEquals(11L, event.getTenantId());
        assertEquals(99L, event.getCreateBy(), "create_by 取操作人而非合同创建人");
        assertEquals(OutboxEvent.STATUS_PENDING, event.getStatus());
        assertEquals(0, event.getRetryCount());
        // 载荷与交付域消费契约一致，LocalDate 能正确序列化
        assertTrue(event.getPayload().contains("\"contractId\":100"), event.getPayload());
        assertTrue(event.getPayload().contains("\"currency\":\"CNY\""), event.getPayload());
        assertTrue(event.getPayload().contains("2027-01-01"), event.getPayload());
    }

    @Test
    @DisplayName("非已签署合同不写事件")
    void recordContractSigned_notSigned_noInsert() {
        Contract contract = Contract.builder()
                .id(100L)
                .status(ContractStatus.PENDING_CONFIRM.getCode())
                .build();

        service.recordContractSigned(contract, 99L);

        verify(outboxEventMapper, never()).insertOutbox(any());
    }

    @Test
    @DisplayName("重复写入被唯一索引挡住（返回 0）不抛异常")
    void recordContractSigned_duplicate_ignored() {
        Contract contract = Contract.builder()
                .id(100L)
                .buyerTenantId(11L)
                .status(ContractStatus.SIGNED.getCode())
                .build();
        when(outboxEventMapper.insertOutbox(any(OutboxEvent.class))).thenReturn(0);

        assertDoesNotThrow(() -> service.recordContractSigned(contract, 99L));
    }

    // ==================== 领取 ====================

    @Test
    @DisplayName("领取批量：选中记录置为发送中")
    void claimBatch_marksClaimedIdsSending() {
        OutboxEvent e1 = OutboxEvent.builder().id(1L).build();
        OutboxEvent e2 = OutboxEvent.builder().id(2L).build();
        when(outboxEventMapper.selectClaimable(100)).thenReturn(List.of(e1, e2));

        List<OutboxEvent> result = service.claimBatch(100);

        assertEquals(2, result.size());
        verify(outboxEventMapper).claimByIds(List.of(1L, 2L));
    }

    @Test
    @DisplayName("领取批量：无到期待发送事件时不做状态更新")
    void claimBatch_empty_noClaimUpdate() {
        when(outboxEventMapper.selectClaimable(100)).thenReturn(List.of());

        List<OutboxEvent> result = service.claimBatch(100);

        assertTrue(result.isEmpty());
        verify(outboxEventMapper, never()).claimByIds(any());
    }

    // ==================== 失败退避 ====================

    @Test
    @DisplayName("首次失败：退避 10 秒，计入第 1 次重试")
    void markFailed_firstFailure_backoffTenSeconds() {
        OutboxEvent event = OutboxEvent.builder().id(1L).retryCount(0).build();

        service.markFailed(event, "boom");

        verify(outboxEventMapper).markFailed(1L, SystemConstants.OUTBOX_MAX_RETRY, 10L, "boom");
    }

    @Test
    @DisplayName("第四次失败：退避取第 4 档 30 分钟（重试计数=3 → 下次为第 4 次）")
    void markFailed_fourthFailure_backoffUsesFourthSlot() {
        OutboxEvent event = OutboxEvent.builder().id(1L).retryCount(3).build();

        service.markFailed(event, "boom");

        verify(outboxEventMapper).markFailed(1L, SystemConstants.OUTBOX_MAX_RETRY, 1800L, "boom");
    }

    @Test
    @DisplayName("超长失败原因截断到 512 字符")
    void markFailed_longError_truncatedToColumnLimit() {
        OutboxEvent event = OutboxEvent.builder().id(1L).retryCount(0).build();
        String longError = "x".repeat(600);

        service.markFailed(event, longError);

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(outboxEventMapper).markFailed(eq(1L), eq(SystemConstants.OUTBOX_MAX_RETRY), eq(10L), captor.capture());
        assertEquals(512, captor.getValue().length());
    }

    // ==================== 重放 ====================

    @Test
    @DisplayName("重放失败终态事件：条件更新命中即成功")
    void replay_failedEvent_resets() {
        when(outboxEventMapper.replayFailed(1L)).thenReturn(1);

        assertDoesNotThrow(() -> service.replay(1L));
    }

    @Test
    @DisplayName("重放非失败终态事件：抛状态不允许")
    void replay_notFailed_throwsStatusInvalid() {
        when(outboxEventMapper.replayFailed(1L)).thenReturn(0);
        when(outboxEventMapper.selectById(1L)).thenReturn(
                OutboxEvent.builder().id(1L).status(OutboxEvent.STATUS_SENT).build());

        BizException e = assertThrows(BizException.class, () -> service.replay(1L));

        assertEquals(11039, e.getCode());
    }

    @Test
    @DisplayName("重放不存在的事件：抛事件不存在")
    void replay_notFound_throwsNotFound() {
        when(outboxEventMapper.replayFailed(404L)).thenReturn(0);
        when(outboxEventMapper.selectById(404L)).thenReturn(null);

        BizException e = assertThrows(BizException.class, () -> service.replay(404L));

        assertEquals(11038, e.getCode());
    }

    // ==================== 统计 / 分页 / 清理 ====================

    @Test
    @DisplayName("统计：各状态计数与最老待发送年龄映射到 VO")
    void stats_mapsRowToVO() {
        OutboxStatsRow row = new OutboxStatsRow();
        row.setPendingCount(3L);
        row.setSendingCount(1L);
        row.setSentCount(100L);
        row.setFailedCount(2L);
        row.setOldestPendingSeconds(120L);
        when(outboxEventMapper.selectStats()).thenReturn(row);

        OutboxStatsVO vo = service.stats();

        assertEquals(3L, vo.getPendingCount());
        assertEquals(1L, vo.getSendingCount());
        assertEquals(100L, vo.getSentCount());
        assertEquals(2L, vo.getFailedCount());
        assertEquals(120L, vo.getOldestPendingSeconds());
    }

    @Test
    @DisplayName("分页参数收敛：页码下限 1、每页上限 100")
    void page_clampsPageParams() {
        when(outboxEventMapper.countPage(null, null, null)).thenReturn(1L);
        when(outboxEventMapper.selectPage(null, null, null, 0, 100))
                .thenReturn(List.of(OutboxEvent.builder().id(1L).status(OutboxEvent.STATUS_FAILED).build()));

        PageResult<OutboxEventVO> result = service.page(0, 1000, null, null, null);

        assertEquals(1, result.getPage());
        assertEquals(100, result.getPageSize());
        assertEquals(1, result.getRecords().size());
        assertEquals("失败终态", result.getRecords().get(0).getStatusDesc());
        verify(outboxEventMapper).selectPage(null, null, null, 0, 100);
    }

    @Test
    @DisplayName("清理：按批循环删除，直到不足一批")
    void cleanupSent_deletesInBatches() {
        when(outboxEventMapper.deleteSentBefore(
                SystemConstants.OUTBOX_SENT_RETENTION_DAYS, SystemConstants.OUTBOX_CLEANUP_BATCH_SIZE))
                .thenReturn(SystemConstants.OUTBOX_CLEANUP_BATCH_SIZE, 0);

        int deleted = service.cleanupSent();

        assertEquals(SystemConstants.OUTBOX_CLEANUP_BATCH_SIZE, deleted);
        verify(outboxEventMapper, times(2)).deleteSentBefore(
                SystemConstants.OUTBOX_SENT_RETENTION_DAYS, SystemConstants.OUTBOX_CLEANUP_BATCH_SIZE);
    }
}
