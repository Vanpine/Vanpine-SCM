package cn.greensmartplanet.gsc.risk.collector;

import cn.greensmartplanet.gsc.risk.enums.RiskEventType;
import lombok.Builder;
import lombok.Value;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 采集器解析出的原始事件草稿（入库前的不可变载体）
 * <p>
 * 约束：{@code externalId} 与 {@code url} 必填（规格 §14「所有事件必须带原文链接」），
 * 解析器在构造前就丢弃缺链接的条目，不会让脏数据流到入库层。
 * {@code severity}/{@code confidence} 是 Phase 0 的源信号基线值，
 * Phase 1 由 Python 抽取服务回填覆盖（规格 §9.1）。
 *
 * @author gsc
 */
@Value
@Builder
public class CollectedEvent {

    /** 源内唯一标识（入库幂等键） */
    String externalId;

    /** 标题（必填） */
    String title;

    /** 摘要 */
    String summary;

    /** 原文链接（必填，http/https 绝对地址） */
    String url;

    /** 原文引用 */
    String evidenceQuote;

    /** 源发布时间（可为空，入库时回填采集时间） */
    LocalDateTime publishedAt;

    /** 事件类型 */
    RiskEventType eventType;

    /** 严重度 0-100 */
    int severity;

    /** 置信度 0-1 */
    BigDecimal confidence;

    /** 涉及国家/地区 */
    List<String> countries;

    /** 涉及行为体 */
    List<String> actors;

    /** 受影响 HS 码 */
    List<String> hsCodes;

    /** 受影响航线 */
    List<String> routes;

    /** 受影响港口 */
    List<String> ports;
}
