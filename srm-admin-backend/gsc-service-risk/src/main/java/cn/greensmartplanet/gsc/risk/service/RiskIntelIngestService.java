package cn.greensmartplanet.gsc.risk.service;

import cn.greensmartplanet.gsc.risk.collector.CollectedEvent;
import cn.greensmartplanet.gsc.risk.dto.IngestSummary;
import cn.greensmartplanet.gsc.risk.entity.RiskIntelSource;

import java.util.List;

/**
 * 事件入库服务：字段校验 + SimHash 合并 + 唯一键幂等写入
 *
 * @author gsc
 */
public interface RiskIntelIngestService {

    /**
     * 把一轮采集结果写入 risk_intel_event。
     * <p>幂等：数据库唯一键 (source_id, external_id) 兜底，重放不会产生重复行。
     *
     * @param source 来源（提供 source_id）
     * @param events 采集器解析出的事件草稿
     * @return 本轮统计
     */
    IngestSummary ingest(RiskIntelSource source, List<CollectedEvent> events);
}
