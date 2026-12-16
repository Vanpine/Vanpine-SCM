package cn.greensmartplanet.gsc.risk.support;

import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.util.function.LongConsumer;

/**
 * 带限频 + 指数退避的 HTTP 客户端（每个数据源一个实例）
 * <p>
 * 一次 {@link #get(String)} 的行为：
 * <ol>
 *   <li>取限频许可（同一源两次请求至少间隔 min-interval，重试也算）；</li>
 *   <li>发起 GET；</li>
 *   <li>429 / 5xx / 网络异常 → 指数退避后重试（间隔 = max(退避, 限频)）；</li>
 *   <li>重试耗尽或遇到 400/403/404 → 抛 {@link RiskFetchException}，由调度器隔离该源。</li>
 * </ol>
 * 不记录请求头与凭据：本能力六个源都无需 key，日志只打源编码、尝试次数和状态码。
 *
 * @author gsc
 */
@Slf4j
public class RiskIntelHttpClient {

    private final String sourceCode;
    private final MinIntervalRateLimiter limiter;
    private final HttpGetTransport transport;
    private final int maxAttempts;
    private final long backoffBaseMillis;
    private final long backoffMaxMillis;
    private final LongConsumer sleeper;

    public RiskIntelHttpClient(String sourceCode,
                               MinIntervalRateLimiter limiter,
                               HttpGetTransport transport,
                               int maxAttempts,
                               long backoffBaseMillis,
                               long backoffMaxMillis) {
        this(sourceCode, limiter, transport, maxAttempts, backoffBaseMillis, backoffMaxMillis, Sleeps::sleep);
    }

    public RiskIntelHttpClient(String sourceCode,
                               MinIntervalRateLimiter limiter,
                               HttpGetTransport transport,
                               int maxAttempts,
                               long backoffBaseMillis,
                               long backoffMaxMillis,
                               LongConsumer sleeper) {
        this.sourceCode = sourceCode;
        this.limiter = limiter;
        this.transport = transport;
        this.maxAttempts = Math.max(maxAttempts, 1);
        this.backoffBaseMillis = Math.max(backoffBaseMillis, 0L);
        this.backoffMaxMillis = Math.max(backoffMaxMillis, backoffBaseMillis);
        this.sleeper = sleeper;
    }

    /**
     * GET 一次（含重试）。
     *
     * @param url 完整地址（不含凭据）
     * @return 响应体字节
     * @throws RiskFetchException 重试耗尽或不可重试的错误
     */
    public byte[] get(String url) throws RiskFetchException {
        // 0. 配置缺失（源地址为空）直接失败，不要带着 null 去打网络
        if (url == null || url.isBlank()) {
            throw new RiskFetchException(sourceCode, 0,
                    "未配置源地址，请检查 gsc.risk-intel.sources 下的 url/index-url", null);
        }
        IOException lastError = null;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            // 1. 限频：同一源两次请求（含重试）至少间隔 min-interval
            limiter.acquire();
            try {
                return transport.get(url);
            } catch (HttpStatusException e) {
                lastError = e;
                if (!e.isRetryable()) {
                    // 400/403/404 属于地址或权限问题，重试只会浪费时间
                    throw new RiskFetchException(sourceCode, attempt, e.getMessage(), e);
                }
                log.warn("[风险采集][{}] 第 {}/{} 次请求返回 {}，准备退避重试",
                        sourceCode, attempt, maxAttempts, e.getStatusCode());
            } catch (IOException e) {
                lastError = e;
                log.warn("[风险采集][{}] 第 {}/{} 次请求失败：{}", sourceCode, attempt, maxAttempts, e.getMessage());
            }
            // 2. 未到最大次数则指数退避（最后一次失败直接抛出，不再空等）
            if (attempt < maxAttempts) {
                sleepQuietly(backoffMillis(attempt));
            }
        }
        throw new RiskFetchException(sourceCode, maxAttempts,
                lastError == null ? "unknown" : lastError.getMessage(), lastError);
    }

    /** 指数退避：base * 2^(attempt-1)，封顶 backoffMax */
    long backoffMillis(int attempt) {
        long delay = backoffBaseMillis;
        for (int i = 1; i < attempt && delay < backoffMaxMillis; i++) {
            delay = delay * 2;
        }
        return Math.min(delay, backoffMaxMillis);
    }

    /** 退避休眠：中断时保留中断标记并向上终止本轮采集 */
    private void sleepQuietly(long millis) {
        if (millis <= 0) {
            return;
        }
        try {
            sleeper.accept(millis);
        } catch (RuntimeException e) {
            Thread.currentThread().interrupt();
            throw e;
        }
    }
}
