package cn.greensmartplanet.gsc.risk.projection;

import lombok.Data;

/**
 * 国家风险聚合投影 —— 按 {@code countries} 数组里的原始标签分组
 * <p>
 * ⚠️ 这里的 {@code rawCountry} 是**未归一化的原始值**（可能是英文名、ISO2、ISO3 或中文名），
 * 由 Service 层经 {@code CountryNormalizer} 合并成 ISO2。不要在这里做归一 —— SQL 做不了，
 * 且归一逻辑必须单点维护。
 *
 * @author gsc
 */
@Data
public class CountryRiskRow {

    /** 原始国家标签（JSON_TABLE 展开 countries 数组后的单个值） */
    private String rawCountry;

    /** 该标签在窗口内关联的事件数（按事件去重） */
    private Integer eventCount;

    /** 该标签在窗口内的最高严重度 0-100 */
    private Integer maxSeverity;

    /** 该标签在窗口内的高危事件数（severity >= 阈值，按事件去重） */
    private Integer highCount;
}
