package cn.greensmartplanet.gsc.risk.ingest;

/**
 * 单轮入库统计（调度日志与单测断言共用口径）
 *
 * @param fetched   采集器返回的有效事件数
 * @param invalid   字段非法被丢弃数（缺链接/缺标题/超长无法归一）
 * @param inserted  实际写入行数（含被标记 MERGED 的重复事件）
 * @param duplicate 被唯一键 (source_id, external_id) 挡掉的重复数（幂等命中）
 * @param merged    SimHash 判定为 24 小时内相似、合并到主事件的条数
 */
public record IngestSummary(int fetched, int invalid, int inserted, int duplicate, int merged) {

    public static IngestSummary empty() {
        return new IngestSummary(0, 0, 0, 0, 0);
    }

    /** 供日志单行展示 */
    public String describe() {
        return "采集 " + fetched + " 条，入库 " + inserted + " 条，重复跳过 " + duplicate
                + " 条，相似合并 " + merged + " 条，非法丢弃 " + invalid + " 条";
    }
}
