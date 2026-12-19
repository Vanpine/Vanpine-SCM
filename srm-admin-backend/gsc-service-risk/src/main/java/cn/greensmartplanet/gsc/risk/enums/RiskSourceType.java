package cn.greensmartplanet.gsc.risk.enums;

/**
 * 数据源类型 — 与 risk_intel_source.source_type 对应
 *
 * @author gsc
 */
public enum RiskSourceType {

    /** 新闻事件流 */
    NEWS,
    /** 自然灾害预警 */
    DISASTER,
    /** 政策/公告 */
    POLICY,
    /** 制裁名单 */
    SANCTION
}
