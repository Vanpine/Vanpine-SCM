package cn.greensmartplanet.gsc.risk.support;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 采集 HTTP 客户端：429/5xx/IO 必须指数退避重试，4xx 必须立即失败，限频对重试同样生效。
 */
class RiskIntelHttpClientTest {

    private final AtomicLong now = new AtomicLong(0L);
    private final List<Long> slept = new ArrayList<>();
    /** 假休眠：记录时长并推进假时钟（限频器与退避共用） */
    private final java.util.function.LongConsumer sleeper = millis -> {
        slept.add(millis);
        now.addAndGet(millis);
    };

    private RiskIntelHttpClient client(HttpGetTransport transport, long minInterval, long backoffBase) {
        return new RiskIntelHttpClient("gdelt",
                new MinIntervalRateLimiter(minInterval, now::get, sleeper),
                transport, 3, backoffBase, 60_000L, sleeper);
    }

    @Test
    @DisplayName("429 重试两次后成功：返回响应体，共请求 3 次")
    void get_429ThenSuccess_retries() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        HttpGetTransport transport = url -> {
            if (calls.incrementAndGet() < 3) {
                throw new HttpStatusException(429, "Please limit requests to one every 5 seconds");
            }
            return "{\"articles\":[]}".getBytes(StandardCharsets.UTF_8);
        };

        byte[] body = client(transport, 5_000L, 5_000L).get("https://api.gdeltproject.org/api/v2/doc/doc?x=1");

        assertArrayEquals("{\"articles\":[]}".getBytes(StandardCharsets.UTF_8), body);
        assertEquals(3, calls.get());
        assertEquals(List.of(5_000L, 10_000L), slept, "退避间隔应为 5s、10s");
    }

    @Test
    @DisplayName("持续 429：重试耗尽后抛 RiskFetchException，尝试 3 次")
    void get_always429_throwsAfterAttempts() {
        AtomicInteger calls = new AtomicInteger();
        HttpGetTransport transport = url -> {
            calls.incrementAndGet();
            throw new HttpStatusException(429, "too many requests");
        };

        RiskFetchException ex = assertThrows(RiskFetchException.class,
                () -> client(transport, 5_000L, 5_000L).get("https://example.com/feed"));

        assertEquals(3, calls.get());
        assertEquals(3, ex.getAttempts());
        assertEquals("gdelt", ex.getSourceCode());
    }

    @Test
    @DisplayName("400 不可重试：只请求 1 次就失败")
    void get_400_failsFast() {
        AtomicInteger calls = new AtomicInteger();
        HttpGetTransport transport = url -> {
            calls.incrementAndGet();
            throw new HttpStatusException(400, "bad request");
        };

        assertThrows(RiskFetchException.class, () -> client(transport, 5_000L, 5_000L).get("https://example.com/x"));
        assertEquals(1, calls.get());
    }

    @Test
    @DisplayName("网络异常同样重试")
    void get_ioException_retries() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        HttpGetTransport transport = url -> {
            if (calls.incrementAndGet() == 1) {
                throw new IOException("connection reset");
            }
            return "ok".getBytes(StandardCharsets.UTF_8);
        };

        byte[] body = client(transport, 5_000L, 5_000L).get("https://example.com/x");

        assertArrayEquals("ok".getBytes(StandardCharsets.UTF_8), body);
        assertEquals(2, calls.get());
    }

    @Test
    @DisplayName("退避小于限频时：两次请求仍被限频拉满间隔")
    void get_backoffSmallerThanInterval_spacingStillEnforced() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        HttpGetTransport transport = url -> {
            if (calls.incrementAndGet() == 1) {
                throw new HttpStatusException(503, "unavailable");
            }
            return "ok".getBytes(StandardCharsets.UTF_8);
        };

        client(transport, 5_000L, 1_000L).get("https://example.com/x");

        // 先退避 1s，再被限频补 4s，合计间隔仍为 5s
        assertEquals(List.of(1_000L, 4_000L), slept);
    }

    @Test
    @DisplayName("源地址未配置：直接失败，不打网络")
    void get_blankUrl_failsFast() {
        AtomicInteger calls = new AtomicInteger();
        HttpGetTransport transport = url -> {
            calls.incrementAndGet();
            return new byte[0];
        };

        assertThrows(RiskFetchException.class, () -> client(transport, 0L, 0L).get("  "));
        assertEquals(0, calls.get());
    }

    @Test
    @DisplayName("指数退避：5s → 10s → 20s，封顶 60s")
    void backoffMillis_exponentialWithCap() {
        RiskIntelHttpClient backoffClient = new RiskIntelHttpClient("test",
                new MinIntervalRateLimiter(0L, now::get, sleeper),
                url -> new byte[0], 10, 5_000L, 60_000L, sleeper);

        assertEquals(5_000L, backoffClient.backoffMillis(1));
        assertEquals(10_000L, backoffClient.backoffMillis(2));
        assertEquals(20_000L, backoffClient.backoffMillis(3));
        assertEquals(40_000L, backoffClient.backoffMillis(4));
        assertEquals(60_000L, backoffClient.backoffMillis(5), "应封顶到 60s");
        assertTrue(backoffClient.backoffMillis(8) <= 60_000L);
    }
}
