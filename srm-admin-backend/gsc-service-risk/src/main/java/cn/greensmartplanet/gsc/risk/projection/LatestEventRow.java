package cn.greensmartplanet.gsc.risk.projection;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 工作台最新事件投影 —— 只取事件流展示所需字段
 * <p>
 * 与 {@link RiskIntelEventRow} 分开是有意的：列表页要摘要与来源名称，
 * 事件流要的是 countries（用于推导中文国家名），两者的 SQL 与索引路径都不同，
 * 合成一个投影会让两个查询互相牵制。
 *
 * @author gsc
 */
@Data
public class LatestEventRow {

    /** 事件主键（雪花 ID，序列化为字符串） */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;

    /** 事件标题 */
    private String title;

    /** 事件类型 */
    private String eventType;

    /** 严重度 0-100 */
    private Integer severity;

    /** 源发布时间 */
    private LocalDateTime publishedAt;

    /** 原文链接 */
    private String url;

    /** 涉及国家的 JSON 数组文本（未归一，Service 层取首个可识别国家转中文名） */
    private String countries;
}
