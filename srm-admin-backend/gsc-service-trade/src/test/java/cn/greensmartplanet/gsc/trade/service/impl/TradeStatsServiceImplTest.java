package cn.greensmartplanet.gsc.trade.service.impl;

import cn.greensmartplanet.gsc.api.trade.dto.TradeStatsDTO;
import cn.greensmartplanet.gsc.trade.mapper.TradeStatsMapper;
import cn.greensmartplanet.gsc.trade.projection.TradeDashboardStatsRow;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 工作台交易域统计：投影行 → 契约 DTO 的字段对应关系。
 * <p>
 * 为什么需要这条用例：10 项计数从「10 次查询各自赋值」改成「1 次查询 + 10 个字段手工搬运」，
 * 采购/供应两套同名指标（xxxBuyer / xxxSupplier）极易搬错位置，而搬错不会报错，
 * 只会让工作台的数字张冠李戴。这里给投影行的每个字段喂不同的值，一旦赋值写反就会失败。
 *
 * @author gsc
 */
@ExtendWith(MockitoExtension.class)
class TradeStatsServiceImplTest {

    @Mock
    private TradeStatsMapper statsMapper;

    @InjectMocks
    private TradeStatsServiceImpl service;

    @Test
    @DisplayName("10 项计数按字段一一映射到 DTO，不串位")
    void getDashboardStats_mapsEveryFieldWithoutSwap() {
        TradeDashboardStatsRow row = new TradeDashboardStatsRow();
        row.setInquiryActive(1);
        row.setInquiryQuoting(2);
        row.setContractActiveBuyer(3);
        row.setContractPendingSupplierBuyer(4);
        row.setContractPendingConfirmBuyer(5);
        row.setContractActiveSupplier(6);
        row.setContractPendingSupplierSupplier(7);
        row.setContractPendingConfirmSupplier(8);
        row.setPendingQuote(9);
        row.setAwardBySupplier(10);
        when(statsMapper.selectDashboardStats(any(), any(), any(), any(), any(), any())).thenReturn(row);

        TradeStatsDTO dto = service.getDashboardStats(13L);

        assertEquals(1, dto.getInquiryActive(), "inquiryActive");
        assertEquals(2, dto.getInquiryQuoting(), "inquiryQuoting");
        assertEquals(3, dto.getContractActiveBuyer(), "contractActiveBuyer");
        assertEquals(4, dto.getContractPendingSupplierBuyer(), "contractPendingSupplierBuyer");
        assertEquals(5, dto.getContractPendingConfirmBuyer(), "contractPendingConfirmBuyer");
        assertEquals(6, dto.getContractActiveSupplier(), "contractActiveSupplier");
        assertEquals(7, dto.getContractPendingSupplierSupplier(), "contractPendingSupplierSupplier");
        assertEquals(8, dto.getContractPendingConfirmSupplier(), "contractPendingConfirmSupplier");
        assertEquals(9, dto.getPendingQuote(), "pendingQuote");
        assertEquals(10, dto.getAwardBySupplier(), "awardBySupplier");
    }

    @Test
    @DisplayName("超管（tenantId=null）：只查平台合同总数，不走租户视角查询")
    void getDashboardStats_superAdmin_onlyContractTotal() {
        when(statsMapper.countAllContract()).thenReturn(42L);

        TradeStatsDTO dto = service.getDashboardStats(null);

        assertEquals(42L, dto.getContractAll());
        assertEquals(0, dto.getInquiryActive(), "超管面板不展示租户视角指标");
        // 租户视角的合并查询一次都不该被调用
        verify(statsMapper, never()).selectDashboardStats(any(), any(), any(), any(), any(), any());
    }
}
