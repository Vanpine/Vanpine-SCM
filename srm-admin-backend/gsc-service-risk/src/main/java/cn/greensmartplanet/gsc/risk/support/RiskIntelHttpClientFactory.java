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
     * @param bulk              是否大文件下载（使用 bulk 读超时）
     */
    public RiskIntelHttpClient create(String sourceCode, long minIntervalMillis, boolean bulk) {
        RiskIntelProperties.Http http = properties.getHttp();

        // 每个源独立请求工厂：超时互不影响，避免大文件下载拖垮小接口
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofMillis(http.getConnectTimeoutMillis()));
        requestFactory.setReadTimeout(Duration.ofMillis(
                bulk ? http.getBulkReadTimeoutMillis() : http.getReadTimeoutMillis()));

        RestClient client = restClientBuilder.clone().requestFactory(requestFactory).build();
        return new RiskIntelHttpClient(
                sourceCode,
                new MinIntervalRateLimiter(minIntervalMillis),
                new RestClientGetTransport(client),
                http.getMaxAttempts(),
                http.getBackoffBaseMillis(),
                http.getBackoffMaxMillis());
    }
}
