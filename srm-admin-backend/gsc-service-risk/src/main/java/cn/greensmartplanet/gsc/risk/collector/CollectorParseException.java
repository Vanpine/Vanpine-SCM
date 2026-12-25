package cn.greensmartplanet.gsc.risk.collector;

/**
 * 源响应无法解析（非预期格式、限流文本、XML 结构损坏）
 * <p>
 * 与网络失败区分：这类错误通常意味着源改版或触发了限流文本响应，
 * 调度层会记录到 risk_intel_source.last_error 并等下一轮再试。
 *
 * @author gsc
 */
public class CollectorParseException extends Exception {

    public CollectorParseException(String message) {
        super(message);
    }

    public CollectorParseException(String message, Throwable cause) {
        super(message, cause);
    }
}
