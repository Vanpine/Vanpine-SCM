package cn.greensmartplanet.gsc.risk.collector;

import java.util.List;

/**
 * 一轮采集的产物：事件 + 需要持久化的增量游标
 * <p>
 * 游标（cursor）只由「按版本/时间戳增量」的源使用：
 * OpenSanctions 用数据集版本，Federal Register 用最后一篇发布日期。
 * 快照式源（OFAC/UN）靠 external_id 幂等做增量，不需要游标。
 *
 * @param events      有效事件
 * @param skipped     解析阶段丢弃条数
 * @param cursor      下一轮增量起点（可空）
 * @param truncated   是否因单轮上限被截断（true 时下一轮会继续拉取剩余部分）
 */
public record CollectorBatch(List<CollectedEvent> events, int skipped, String cursor, boolean truncated) {

    public static CollectorBatch of(List<CollectedEvent> events, int skipped) {
        return new CollectorBatch(events, skipped, null, false);
    }

    public static CollectorBatch empty() {
        return new CollectorBatch(List.of(), 0, null, false);
    }
}
