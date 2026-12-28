package cn.greensmartplanet.gsc.risk.client;

import cn.greensmartplanet.gsc.risk.support.Texts;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.URI;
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
        // ⚠️ 必须传 java.net.URI，不能传 String。
        // RestClient.uri(String) 会把入参当 **URI 模板**再编码一次：调用方已经转义好的
        // %20 / %22 会被翻成 %2520 / %2522，服务端解一次后拿到字面量 "%20"，
        // 查询参数直接变乱码 —— GDELT 因此报 "keywords were too short or too common"，
        // 表现就是「这个源永远采不到数据」。传 URI 对象则按原样使用，不再二次编码。
        URI target;
        try {
            target = URI.create(url);
        } catch (IllegalArgumentException e) {
            throw new IOException("非法请求地址：" + url, e);
        }
        return client
                .get()
                .uri(target)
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
