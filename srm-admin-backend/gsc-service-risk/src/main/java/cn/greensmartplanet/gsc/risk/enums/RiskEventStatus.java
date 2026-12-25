package cn.greensmartplanet.gsc.risk.enums;

/**
 * 事件处理状态
 * <p>
 * Phase 0 只做采集入库，所有新事件都是 {@link #RAW}；
 * Phase 1 抽取服务回写后置为 {@link #NORMALIZED}；
 * SimHash 判定的 24 小时内相似重复事件置为 {@link #MERGED} 并记录主事件，
 * 既保留「多源印证」证据，又不让它进入日报与告警。
 *
 * @author gsc
 */
public enum RiskEventStatus {

    /** 原始采集，未抽取 */
    RAW,
    /** 已抽取归一 */
    NORMALIZED,
    /** 与窗口内已有事件相似，合并到主事件 */
    MERGED,
    /** 低置信度/无效内容，丢弃 */
    DISCARDED
}
