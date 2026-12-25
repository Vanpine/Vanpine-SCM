package cn.greensmartplanet.gsc.api.risk.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 地缘风险国家聚合契约 DTO —— 工作台世界地图的着色数据
 * <p>
 * 一条记录对应地图上的一个国家。计数类字段用 {@code int} 基本类型，
 * 降级或空数据时自然为 0，调用方无需判空。
 *
 * @author gsc
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RiskIntelCountryRiskDTO {

    /** ISO 3166-1 alpha-2 国家码（地图 echarts 用的小写两字母码由前端转换） */
    private String countryCode;

    /** 中文国家名（地图 tooltip 直接展示） */
    private String nameZh;

    /** 窗口内该国相关事件数 */
    private int eventCount;

    /** 窗口内该国高危事件数（severity >= 75） */
    private int highCount;

    /** 窗口内该国最高严重度 0-100，地图色阶依据 */
    private int maxSeverity;
}
