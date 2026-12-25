package cn.greensmartplanet.gsc.api.risk.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 地缘风险事件类型分布契约 DTO —— 工作台「风险类型分布」条形区
 *
 * @author gsc
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RiskIntelTypeCountDTO {

    /** 事件类型：POLICY/SANCTION/EXPORT_CONTROL/TARIFF/CONFLICT/ROUTE_DISRUPTION/PORT_CONGESTION/WEATHER/OTHER */
    private String eventType;

    /** 窗口内该类型的事件数 */
    private int count;
}
