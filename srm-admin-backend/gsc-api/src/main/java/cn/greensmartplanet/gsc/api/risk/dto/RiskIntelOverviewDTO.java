package cn.greensmartplanet.gsc.api.risk.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

/**
 * 地缘风险工作台概览契约 DTO —— 平台域工作台 BFF 经 Feign 聚合的全部风险数据
 * <p>
 * 一次调用带回 KPI + 地图 + 类型分布 + 最新事件，避免工作台轮询时对风险域发多个请求
 * （CLAUDE.md §8.1 第 1 条：禁止循环远程调用）。
 * <p>
 * 所有集合字段在构造时兜底为空列表，降级与空数据场景下调用方无需判空。
 *
 * @author gsc
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RiskIntelOverviewDTO {

    /** 近 24 小时高危事件数（severity >= 75）。固定 24h，不随地图窗口变化 */
    private int highSeverity24h;

    /** 今日（自然日 0 点起）新增事件数 */
    private int todayNew;

    /** 窗口内涉及的国家数（归一化后的 ISO2 数量） */
    private int countryCount;

    /** 窗口内有产出的数据源数 */
    private int sourceCount;

    /** 地图数据：按国家聚合，按最高严重度倒序 */
    @Builder.Default
    private List<RiskIntelCountryRiskDTO> countries = new ArrayList<>();

    /** 类型分布：按事件数倒序 */
    @Builder.Default
    private List<RiskIntelTypeCountDTO> types = new ArrayList<>();

    /** 最新事件（按发布时间倒序，条数由调用方指定） */
    @Builder.Default
    private List<RiskIntelEventBriefDTO> latest = new ArrayList<>();

    /**
     * 空概览 —— 降级与无数据时使用
     * <p>
     * 全 0 + 空列表，让工作台照常渲染（与 DeliveryStatsDTO 的降级口径一致）。
     */
    public static RiskIntelOverviewDTO empty() {
        return RiskIntelOverviewDTO.builder().build();
    }
}
