package cn.greensmartplanet.gsc.risk.collector;

/**
 * 数据源采集器
 * <p>
 * 约定：
 * <ol>
 *   <li>{@link #sourceCode()} 与 risk_intel_source.source_code 一致（入库定位 source_id）；</li>
 *   <li>每个实现持有自己的 HTTP 客户端（独立限频 + 独立超时），失败只抛给调度器，
 *       不吞异常、不影响其它源（规格 §14）；</li>
 *   <li>返回的事件必须带 externalId 与原文链接。</li>
 * </ol>
 *
 * @author gsc
 */
public interface RiskEventCollector {

    /** 源编码 */
    String sourceCode();

    /** 源名称（写日志用） */
    String sourceName();

    /**
     * 采集一轮。
     *
     * @param cursor 上一轮持久化的增量游标（快照式源传 null 即可，它们靠 external_id 幂等做增量）
     * @return 事件 + 本轮结束后的新游标
     * @throws Exception 网络/解析失败（由调度器隔离并记录 risk_intel_source.last_error）
     */
    CollectorBatch collect(String cursor) throws Exception;
}
