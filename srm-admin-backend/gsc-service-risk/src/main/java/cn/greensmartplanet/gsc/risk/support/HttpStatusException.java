package cn.greensmartplanet.gsc.risk.support;

import java.io.IOException;

/**
 * 外部源返回非 2xx 状态码
 * <p>
 * 只带状态码与响应体片段（不超过 200 字符），不记录请求头/密钥 —— 本能力所有源都无需 key，
 * 但这条约束对后续接入付费源同样生效（规格 §14：日志不记录敏感密钥）。
 *
 * @author gsc
 */
public class HttpStatusException extends IOException {

    private final int statusCode;

    public HttpStatusException(int statusCode, String bodySnippet) {
        super("HTTP " + statusCode + (bodySnippet == null || bodySnippet.isBlank() ? "" : ": " + bodySnippet));
        this.statusCode = statusCode;
    }

    public int getStatusCode() {
        return statusCode;
    }

    /**
     * 是否值得重试。
     * <p>429（限流）与 5xx（源端故障）重试；其余 4xx（400/403/404）是配置或地址问题，重试无意义。
     */
    public boolean isRetryable() {
        return statusCode == 408 || statusCode == 429 || statusCode >= 500;
    }
}
