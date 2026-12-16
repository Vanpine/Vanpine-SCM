package cn.greensmartplanet.gsc.risk.support;

import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * 基于框架 RestClient 的 GET 传输实现
 * <p>
 * 用 {@code exchange} 而不是 {@code retrieve}：需要拿到状态码自己判断可重试性
 * （429 限流要退避重试，400/403 直接失败），同时把非 2xx 的响应体片段带进异常便于排查。
 *
 * @author gsc
 */
public class RestClientGetTransport implements HttpGetTransport {

    /** 非 2xx 响应体片段上限（防止把整页 HTML 打进日志） */
    private static final int SNIPPET_LIMIT = 200;

    private final RestClient client;

    public RestClientGetTransport(RestClient client) {
        this.client = client;
    }

    @Override
    public byte[] get(String url) throws IOException {
        return client
                .get()
                .uri(url)
                .exchange((request, response) -> {
                    int status = response.getStatusCode().value();
                    byte[] body = readBody(response.getBody());
                    if (status >= 200 && status < 300) {
                        return body;
                    }
                    String snippet = Texts.abbreviate(new String(body, StandardCharsets.UTF_8), SNIPPET_LIMIT);
                    throw new HttpStatusException(status, snippet);
                });
    }

    /** 204/304 等场景响应体可能为 null，统一按空字节处理 */
    private static byte[] readBody(InputStream inputStream) throws IOException {
        return inputStream == null ? new byte[0] : inputStream.readAllBytes();
    }
}
