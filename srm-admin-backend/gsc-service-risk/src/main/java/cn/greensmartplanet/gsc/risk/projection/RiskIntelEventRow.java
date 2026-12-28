package cn.greensmartplanet.gsc.risk.projection;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 地缘风险事件列表投影（联表 risk_intel_source 带出源编码与源名称）
 * <p>
 * 字段名与 {@code RiskIntelEventMapper.xml} 中的 SQL 别名一一对应，禁止改成下划线或 Map 取值。
 * 雪花主键 {@code id} 显式钉死为字符串，避免前端 JS 数字精度丢失。
 *
 * @author gsc
 */
@Data
public class RiskIntelEventRow {

    /** 事件主键（雪花 ID，序列化为字符串） */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;

    /** 事件标题 */
    private String title;

    /** 事件摘要（源原文摘要，未做归一） */
    private String summary;

    /** 原文链接（可追溯证据） */
    private String url;

    /** 事件类型：POLICY/SANCTION/EXPORT_CONTROL/TARIFF/CONFLICT/ROUTE_DISRUPTION/PORT_CONGESTION/WEATHER/OTHER */
    private String eventType;

    /** 严重度 0-100（Phase 0 为源信号基线，Phase 1 由抽取服务覆盖） */
    private Integer severity;

    /** 置信度 0-1 */
    private BigDecimal confidence;

    /** 源发布时间（源未提供时为 null，前端用 fetchedAt 兜底） */
    private LocalDateTime publishedAt;

    /** 采信时间（入库时间） */
    private LocalDateTime fetchedAt;

    /** 状态：RAW/NORMALIZED/MERGED/DISCARDED */
    private String status;

    /** 来源编码（如 gdelt / gdacs），联表 risk_intel_source 得到 */
    private String sourceCode;

    /** 来源中文名（如 GDACS 全球灾害预警 RSS），联表 risk_intel_source 得到 */
    private String sourceName;
}
