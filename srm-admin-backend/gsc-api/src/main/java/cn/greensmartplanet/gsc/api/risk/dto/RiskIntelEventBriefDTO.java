package cn.greensmartplanet.gsc.api.risk.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 地缘风险事件摘要契约 DTO —— 工作台「最新风险动态」事件流
 * <p>
 * 只带展示必需字段。{@code url} 是原文链接，用于可追溯（规格要求每条风险必须能点回源），
 * 不含摘要正文，避免工作台响应体过大。
 *
 * @author gsc
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RiskIntelEventBriefDTO {

    /** 事件主键（雪花 ID 序列化为字符串，防跨服务与前端精度丢失） */
    private String id;

    /** 事件标题 */
    private String title;

    /** 事件类型：POLICY/SANCTION/EXPORT_CONTROL/TARIFF/CONFLICT/ROUTE_DISRUPTION/PORT_CONGESTION/WEATHER/OTHER */
    private String eventType;

    /** 严重度 0-100 */
    private int severity;

    /** 涉及国家的首个可识别国家的 ISO2 中文名，识别不到为 null */
    private String countryNameZh;

    /** 源发布时间 */
    private LocalDateTime publishedAt;

    /** 原文链接（强制非空，采集侧已校验） */
    private String url;
}
