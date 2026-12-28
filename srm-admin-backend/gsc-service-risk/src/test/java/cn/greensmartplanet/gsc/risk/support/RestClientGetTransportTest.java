package cn.greensmartplanet.gsc.risk.support;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 传输层 URL 保真：查询串里的百分号转义必须原样到达服务端
 * <p>
 * 回归背景（2026-12-26）：GDELT 一直采不到数据，报
 * {@code One or more of your keywords were too short...: (sanctions20or20tariff20or...}。
 * 原因是 {@code RestClient.uri(String)} 把入参当 **URI 模板**处理，
 * {@code %20} 里的 {@code %} 被吃掉，服务端收到 {@code sanctions20or20tariff} 这种乱码查询。
 * 这条用例把「服务端实际收到的 rawQuery」钉死。
 */
class RestClientGetTransportTest {

    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    /** 启一个只回显 rawQuery 的本地服务，返回 [transport, 捕获引用] */
    private Object[] echoServer() throws Exception {
        AtomicReference<String> captured = new AtomicReference<>();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/echo", exchange -> {
            captured.set(exchange.getRequestURI().getRawQuery());
            byte[] body = "ok".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        RestClient client = RestClient.create();
        return new Object[]{new RestClientGetTransport(client), captured,
                "http://127.0.0.1:" + server.getAddress().getPort() + "/echo"};
    }

    @Test
    @DisplayName("查询串里的 %20 / %22 必须原样到达服务端，不能被二次编码或吞掉")
    void get_preservesPercentEncoding() throws Exception {
        Object[] ctx = echoServer();
        RestClientGetTransport transport = (RestClientGetTransport) ctx[0];
        @SuppressWarnings("unchecked")
        AtomicReference<String> captured = (AtomicReference<String>) ctx[1];
        String base = (String) ctx[2];

        transport.get(base + "?query=sanctions%20OR%20tariff%20OR%20%22export%20control%22&mode=artlist");

        assertEquals("query=sanctions%20OR%20tariff%20OR%20%22export%20control%22&mode=artlist",
                captured.get(), "百分号转义在传输层被改写了 —— 数据源会收到乱码查询");
    }
}
