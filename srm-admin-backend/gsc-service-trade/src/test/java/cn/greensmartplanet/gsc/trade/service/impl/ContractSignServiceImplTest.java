package cn.greensmartplanet.gsc.trade.service.impl;

import cn.greensmartplanet.gsc.common.enums.ContractStatus;
import cn.greensmartplanet.gsc.common.exception.BizException;
import cn.greensmartplanet.gsc.trade.entity.Contract;
import cn.greensmartplanet.gsc.trade.mapper.ContractMapper;
import cn.greensmartplanet.gsc.trade.service.NotificationService;
import cn.greensmartplanet.gsc.trade.service.OutboxEventService;
import cn.greensmartplanet.gsc.trade.support.ContractAccessValidator;
import cn.greensmartplanet.gsc.trade.support.ProfileNameHelper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 合同签署写 Outbox 事件：
 * <p>
 * 1. 上传盖章件（对方已上传时直接 signed）与确认盖章件（pending_confirm → signed）两条路径
 *    进入已签署都要同事务写入签署事件，否则交付域不会生成首批交付单。
 * 2. 未进入已签署不能写事件（避免误触发交付单）。
 * 3. 确认盖章件校验对方盖章件必须读 key 字段（上传接口只写 key，历史 URL 字段已废弃）。
 *
 * @author gsc
 */
@ExtendWith(MockitoExtension.class)
class ContractSignServiceImplTest {

    private static final Long CONTRACT_ID = 100L;
    private static final Long BUYER_TENANT = 11L;
    private static final Long SUPPLIER_TENANT = 22L;
    private static final Long USER_ID = 99L;

    @Mock
    private ContractMapper contractMapper;
    @Mock
    private ContractAccessValidator contractAccessValidator;
    @Mock
    private NotificationService notificationService;
    @Mock
    private ProfileNameHelper profileNameHelper;
    @Mock
    private OutboxEventService outboxEventService;

    @InjectMocks
    private ContractSignServiceImpl service;

    /** 构造待确认盖章件状态的合同 */
    private Contract pendingConfirm() {
        return Contract.builder()
                .id(CONTRACT_ID)
                .buyerTenantId(BUYER_TENANT)
                .supplierTenantId(SUPPLIER_TENANT)
                .status(ContractStatus.PENDING_CONFIRM.getCode())
                .title("测试合同")
                .build();
    }

    /** 构造已签署状态的合同（用于模拟库内最新状态） */
    private Contract signed() {
        return Contract.builder()
                .id(CONTRACT_ID)
                .buyerTenantId(BUYER_TENANT)
                .supplierTenantId(SUPPLIER_TENANT)
                .status(ContractStatus.SIGNED.getCode())
                .title("测试合同")
                .build();
    }

    @Test
    @DisplayName("确认盖章件（买方）：确认后为已签署 → 同事务写 Outbox 签署事件")
    void confirmSign_signedAfterConfirm_recordsOutboxEvent() {
        Contract pending = pendingConfirm();
        pending.setSupplierSignAttachmentKey("supplier/key");
        when(contractAccessValidator.getContractAnyParty(CONTRACT_ID, BUYER_TENANT)).thenReturn(pending);
        when(contractMapper.confirmSign(CONTRACT_ID, BUYER_TENANT, USER_ID)).thenReturn(1);
        Contract latest = signed();
        when(contractMapper.selectById(CONTRACT_ID)).thenReturn(latest);

        service.confirmSign(CONTRACT_ID, BUYER_TENANT, USER_ID);

        verify(outboxEventService).recordContractSigned(latest, USER_ID);
    }

    @Test
    @DisplayName("确认盖章件：校验对方盖章件读 key 字段，不读已废弃的 URL 字段")
    void confirmSign_readsCounterpartKeyNotLegacyUrl() {
        Contract pending = pendingConfirm();
        // 历史 URL 字段有值但 key 为空：真实上传接口只写 key，必须按 key 判定
        pending.setSupplierSignAttachmentUrl("https://legacy/url");
        when(contractAccessValidator.getContractAnyParty(CONTRACT_ID, BUYER_TENANT)).thenReturn(pending);

        assertThrows(BizException.class, () -> service.confirmSign(CONTRACT_ID, BUYER_TENANT, USER_ID));

        verify(contractMapper, never()).confirmSign(any(), any(), any());
        verify(outboxEventService, never()).recordContractSigned(any(), any());
    }

    @Test
    @DisplayName("确认盖章件（供应方）：读买方盖章件 key，成功后写事件")
    void confirmSign_supplierConfirm_usesBuyerKey() {
        Contract pending = pendingConfirm();
        pending.setBuyerSignAttachmentKey("buyer/key");
        when(contractAccessValidator.getContractAnyParty(CONTRACT_ID, SUPPLIER_TENANT)).thenReturn(pending);
        when(contractMapper.confirmSign(CONTRACT_ID, SUPPLIER_TENANT, USER_ID)).thenReturn(1);
        Contract latest = signed();
        when(contractMapper.selectById(CONTRACT_ID)).thenReturn(latest);

        service.confirmSign(CONTRACT_ID, SUPPLIER_TENANT, USER_ID);

        verify(outboxEventService).recordContractSigned(latest, USER_ID);
    }

    @Test
    @DisplayName("确认盖章件：更新成功但库内仍非已签署 → 不写事件")
    void confirmSign_latestNotSigned_noEvent() {
        Contract pending = pendingConfirm();
        pending.setSupplierSignAttachmentKey("supplier/key");
        when(contractAccessValidator.getContractAnyParty(CONTRACT_ID, BUYER_TENANT)).thenReturn(pending);
        when(contractMapper.confirmSign(CONTRACT_ID, BUYER_TENANT, USER_ID)).thenReturn(1);
        // 模拟异常状态：SQL 更新成功但状态未变为 signed
        when(contractMapper.selectById(CONTRACT_ID)).thenReturn(pending);

        service.confirmSign(CONTRACT_ID, BUYER_TENANT, USER_ID);

        verify(outboxEventService, never()).recordContractSigned(any(), any());
    }

    @Test
    @DisplayName("上传盖章件：对方已上传 → 本次上传直接变为已签署，写 Outbox 事件")
    void uploadSign_becomesSigned_recordsOutboxEvent() {
        Contract pending = pendingConfirm();
        pending.setSupplierSignAttachmentKey("supplier/key");
        when(contractAccessValidator.getContractAnyParty(CONTRACT_ID, BUYER_TENANT)).thenReturn(pending);
        when(contractMapper.uploadSign(CONTRACT_ID, BUYER_TENANT, USER_ID, "buyer/key2")).thenReturn(1);
        Contract latest = signed();
        when(contractMapper.selectById(CONTRACT_ID)).thenReturn(latest);

        service.uploadSign(CONTRACT_ID, BUYER_TENANT, USER_ID, "buyer/key2");

        verify(outboxEventService).recordContractSigned(latest, USER_ID);
    }

    @Test
    @DisplayName("上传盖章件：对方尚未上传 → 仍为待确认，不写事件")
    void uploadSign_notSigned_noEvent() {
        Contract pending = pendingConfirm();
        when(contractAccessValidator.getContractAnyParty(CONTRACT_ID, BUYER_TENANT)).thenReturn(pending);
        when(contractMapper.uploadSign(CONTRACT_ID, BUYER_TENANT, USER_ID, "buyer/key2")).thenReturn(1);
        when(contractMapper.selectById(CONTRACT_ID)).thenReturn(pending);

        service.uploadSign(CONTRACT_ID, BUYER_TENANT, USER_ID, "buyer/key2");

        verify(outboxEventService, never()).recordContractSigned(any(), any());
    }
}
