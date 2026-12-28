package cn.greensmartplanet.gsc.delivery.service.impl;

import cn.greensmartplanet.gsc.api.delivery.dto.DeliveryStatsDTO;
import cn.greensmartplanet.gsc.delivery.mapper.DeliveryStatsMapper;
import cn.greensmartplanet.gsc.delivery.projection.DeliveryDashboardStatsRow;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.when;

/**
 * 工作台交付域统计：投影行 → 契约 DTO 的字段对应关系。
 * <p>
 * 为什么需要这条用例：6 项计数从「6 次查询各自赋值」改成「1 次查询 + 6 个字段手工搬运」，
 * 采购方/供应方、待处理/超期这几组指标名字相近，搬错不会报错，
 * 只会让工作台上的待办数字张冠李戴。这里每项喂不同的值，赋值写反就会失败。
 *
 * @author gsc
 */
@ExtendWith(MockitoExtension.class)
class DeliveryStatsServiceImplTest {

    @Mock
    private DeliveryStatsMapper statsMapper;

    @InjectMocks
    private DeliveryStatsServiceImpl service;

    @Test
    @DisplayName("6 项计数按字段一一映射到 DTO，不串位")
    void getDashboardStats_mapsEveryFieldWithoutSwap() {
        DeliveryDashboardStatsRow row = new DeliveryDashboardStatsRow();
        row.setDeliveryBuyerToReceive(1);
        row.setDeliveryBuyerToAccept(2);
        row.setDeliverySupplierToShip(3);
        row.setOverdueUnshipped(4);
        row.setOverdueUnreceived(5);
        row.setOverdueUnaccepted(6);
        when(statsMapper.selectDashboardStats(any(), any(), any(), any(), anyInt())).thenReturn(row);

        DeliveryStatsDTO dto = service.getDashboardStats(13L);

        assertEquals(1, dto.getDeliveryBuyerToReceive(), "deliveryBuyerToReceive");
        assertEquals(2, dto.getDeliveryBuyerToAccept(), "deliveryBuyerToAccept");
        assertEquals(3, dto.getDeliverySupplierToShip(), "deliverySupplierToShip");
        assertEquals(4, dto.getOverdueUnshipped(), "overdueUnshipped");
        assertEquals(5, dto.getOverdueUnreceived(), "overdueUnreceived");
        assertEquals(6, dto.getOverdueUnaccepted(), "overdueUnaccepted");
    }
}
