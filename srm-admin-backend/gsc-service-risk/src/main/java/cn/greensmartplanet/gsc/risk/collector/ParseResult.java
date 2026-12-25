package cn.greensmartplanet.gsc.risk.collector;

import java.util.List;

/**
 * 解析结果：有效事件 + 被丢弃条数
 * <p>
 * 丢弃原因固定为三类（解析器内已判定，不在这里记录具体内容，避免日志带出整段原文）：
 * 缺原文链接、缺唯一标识、临时/测试记录。条数会被调度器打日志——
 * 宁可多一行告警日志，也不做静默截断。
 *
 * @param events  有效事件
 * @param skipped 丢弃条数
 */
public record ParseResult(List<CollectedEvent> events, int skipped) {

    public static ParseResult of(List<CollectedEvent> events, int skipped) {
        return new ParseResult(events, skipped);
    }

    public static ParseResult empty() {
        return new ParseResult(List.of(), 0);
    }
}
