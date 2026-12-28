package cn.greensmartplanet.gsc.risk.support;

import cn.greensmartplanet.gsc.risk.config.RiskIntelProperties;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;

/**
 * 按源创建 HTTP 客户端（每个源一个：独立限频、独立超时）
 * <p>
 * 大文件源（OFAC 约 6MB、OpenSanctions 约 70MB）使用更长的读超时，
 * 避免全局读超时把正常下载截断成「采集失败」。
 *
 * @author gsc
 */
@Component
public class RiskIntelHttpClientFactory {

    private final RestClient.Builder restClientBuilder;
    private final RiskIntelProperties properties;

    public RiskIntelHttpClientFactory(RestClient.Builder restClientBuilder, RiskIntelProperties properties) {
        this.restClientBuilder = restClientBuilder;
        this.properties = properties;
    }

    /**
     * 创建某源的客户端。
     *
     * @param sourceCode        源编码（日志用）
     * @param minIntervalMillis 该源最小请求间隔（规格 §14：1 请求 / 5–10 秒）
     */
    public RiskIntelHttpClient create(String sourceCode, long minIntervalMillis) {
        return create(sourceCode, minIntervalMillis, null, null, null);
    }

    /**
     * 创建某源的客户端，可覆盖重试参数（为空的项回落到全局 {@code gsc.risk-intel.http} 配置）。
     * <p>
     * 目前只有 GDELT 用到覆盖：它对出口 IP 有未公开的请求配额，用超后长时间 429，
     * 重试只会更快耗尽配额，因此把单轮尝试次数压到 1（见 {@code gsc.risk-intel.sources.gdelt}）。
     */
    public RiskIntelHttpClient create(String sourceCode, long minIntervalMillis,
                                      Integer maxAttempts, Long backoffBaseMillis, Long backoffMaxMillis) {
        RiskIntelProperties.Http http = properties.getHttp();

        // 每个源独立请求工厂：超时互不影响，避免大文件下载拖垮小接口
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofMillis(http.getConnectTimeoutMillis()));
        requestFactory.setReadTimeout(Duration.ofMillis(http.getReadTimeoutMillis()));

        RestClient client = restClientBuilder.clone().requestFactory(requestFactory).build();
        return new RiskIntelHttpClient(
                sourceCode,
                new MinIntervalRateLimiter(minIntervalMillis),
                new RestClientGetTransport(client),
                maxAttempts == null ? http.getMaxAttempts() : maxAttempts,
                backoffBaseMillis == null ? http.getBackoffBaseMillis() : backoffBaseMillis,
                backoffMaxMillis == null ? http.getBackoffMaxMillis() : backoffMaxMillis);
    }
}
