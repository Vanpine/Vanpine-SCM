package cn.greensmartplanet.gsc.delivery.service.impl;

import cn.greensmartplanet.gsc.api.supplier.ProfileClient;
import cn.greensmartplanet.gsc.api.trade.ContractClient;
import cn.greensmartplanet.gsc.api.trade.dto.ContractInfoDTO;
import cn.greensmartplanet.gsc.common.enums.ContractStatus;
import cn.greensmartplanet.gsc.common.exception.BizException;
import cn.greensmartplanet.gsc.common.exception.ErrorCode;
import cn.greensmartplanet.gsc.delivery.entity.Delivery;
import cn.greensmartplanet.gsc.delivery.mapper.ContractBatchPlanMapper;
import cn.greensmartplanet.gsc.delivery.mapper.DeliveryLogisticsEventMapper;
import cn.greensmartplanet.gsc.delivery.mapper.DeliveryMapper;
import cn.greensmartplanet.gsc.delivery.service.NotificationService;
import cn.greensmartplanet.gsc.delivery.support.DeliveryAssessmentService;
import cn.greensmartplanet.gsc.delivery.support.DeliveryNoGenerator;
import cn.greensmartplanet.gsc.delivery.support.DeliveryTraceSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 批次号分配的并发保护。
 * <p>
 * 回归背景（2026-12-26）：合同签署自动建首批走「先 count 后 insert」，
 * 手动建单与部分发货拆批走「selectMaxBatchNo + 1 后 insert」，都是读-改-写。
 * 多实例 / MQ 重投 / 用户连点时，两个请求会读到同样的计数或最大号，建出重复批次。
 * <p>
 * ⚠️ 不能靠 (contract_id, batch_no) 唯一索引兜底：残次品补发**故意**复用原批批次号，
 * 唯一约束会把补发路径直接挡死。所以这里锁的是「合同」而不是「批次号」。
 */
@ExtendWith(MockitoExtension.class)
class DeliveryLifecycleServiceImplBatchLockTest {

    @Mock
    private DeliveryMapper deliveryMapper;
    @Mock
    private ContractBatchPlanMapper contractBatchPlanMapper;
    @Mock
    private DeliveryLogisticsEventMapper logisticsEventMapper;
    @Mock
    private ContractClient contractClient;
    @Mock
    private ProfileClient profileClient;
    @Mock
    private NotificationService notificationService;
    @Mock
    private DeliveryNoGenerator deliveryNoGenerator;
    @Mock
    private DeliveryTraceSupport traceSupport;
    @Mock
    private DeliveryAssessmentService assessmentService;
    @Mock
    private StringRedisTemplate stringRedisTemplate;
    @Mock
    private ValueOperations<String, String> valueOps;

    private DeliveryLifecycleServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new DeliveryLifecycleServiceImpl(deliveryMapper, contractBatchPlanMapper,
                logisticsEventMapper, contractClient, profileClient, notificationService,
                deliveryNoGenerator, traceSupport, assessmentService, stringRedisTemplate);
    }

    @Test
    @DisplayName("同一合同并发建批：等不到锁时抛业务异常，不落库也不生成编号")
    void createFromContract_lockHeld_throwsWithoutInsert() {
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOps);
        // 锁一直被别的实例持有（20 次重试全部失败，约 1 秒后放弃）
        when(valueOps.setIfAbsent(anyString(), any(), any(Duration.class))).thenReturn(false);

        BizException e = assertThrows(BizException.class,
                () -> service.createFromContract(signedContract(12L)));

        assertEquals(ErrorCode.DELIVERY_BATCH_BUSY.getCode(), e.getCode());
        verify(deliveryMapper, never()).insert(any(Delivery.class));
        verify(deliveryNoGenerator, never()).generate();
    }

    @Test
    @DisplayName("抢到锁：正常判重；已有交付单则直接返回，不重复建首批")
    void createFromContract_lockAcquired_existingDeliveryReturnsEarly() {
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.setIfAbsent(anyString(), any(), any(Duration.class))).thenReturn(true);
        when(deliveryMapper.countByContract(12L)).thenReturn(1);

        service.createFromContract(signedContract(12L));

        verify(deliveryMapper, never()).insert(any(Delivery.class));
        verify(deliveryNoGenerator, never()).generate();
    }

    /** 已签署状态的合同契约 DTO（只填本例用到的字段） */
    private static ContractInfoDTO signedContract(Long id) {
        ContractInfoDTO contract = new ContractInfoDTO();
        contract.setId(id);
        contract.setStatus(ContractStatus.SIGNED.getCode());
        return contract;
    }
}
