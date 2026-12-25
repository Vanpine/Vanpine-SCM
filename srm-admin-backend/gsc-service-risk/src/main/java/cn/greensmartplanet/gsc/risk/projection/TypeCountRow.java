package cn.greensmartplanet.gsc.risk.projection;

import lombok.Data;

/**
 * 事件类型分布投影 —— 按 event_type 分组的计数
 *
 * @author gsc
 */
@Data
public class TypeCountRow {

    /** 事件类型：POLICY/SANCTION/EXPORT_CONTROL/TARIFF/CONFLICT/ROUTE_DISRUPTION/PORT_CONGESTION/WEATHER/OTHER */
    private String eventType;

    /** 该类型在窗口内的事件数 */
    private Integer eventCount;
}
