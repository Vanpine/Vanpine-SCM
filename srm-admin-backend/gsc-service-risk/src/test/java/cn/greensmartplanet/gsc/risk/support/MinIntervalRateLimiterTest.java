package cn.greensmartplanet.gsc.risk.support;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 限频器：同一源两次请求的间隔必须 ≥ min-interval（规格 §14「1 请求 / 5–10 秒」）。
 * <p>用假时钟 + 假休眠，单测不真的等待 5 秒。
 */
class MinIntervalRateLimiterTest {

    private final AtomicLong now = new AtomicLong(0L);
    private final List<Long> slept = new ArrayList<>();

    /** 假休眠：记录时长并把假时钟往前推 */
    private final MinIntervalRateLimiter limiter = new MinIntervalRateLimiter(5_000, now::get, millis -> {
        slept.add(millis);
        now.addAndGet(millis);
    });

    @Test
    @DisplayName("首次请求不等待")
    void acquire_firstCall_noWait() {
        limiter.acquire();

        assertTrue(slept.isEmpty(), "首次请求不应休眠");
    }

    @Test
    @DisplayName("紧接着的第二次请求：补足 5000ms 间隔")
    void acquire_secondCall_waitsFullInterval() {
        limiter.acquire();
        limiter.acquire();

        assertEquals(List.of(5_000L), slept);
        assertEquals(5_000L, now.get());
    }

    @Test
    @DisplayName("已过去 2 秒：只补 3 秒，不重复等满")
    void acquire_partialElapsed_waitsRemainder() {
        limiter.acquire();
        now.addAndGet(2_000L);
        limiter.acquire();

        assertEquals(List.of(3_000L), slept);
        assertEquals(5_000L, now.get());
    }

    @Test
    @DisplayName("间隔已过：不等待")
    void acquire_intervalElapsed_noWait() {
        limiter.acquire();
        now.addAndGet(6_000L);
        limiter.acquire();

        assertTrue(slept.isEmpty(), "间隔已过不应休眠");
    }

    @Test
    @DisplayName("连续 3 次请求：累计等待 ≥ 2 × 间隔，真实生效")
    void acquire_threeCalls_totalWaitAtLeastTwoIntervals() {
        limiter.acquire();
        limiter.acquire();
        limiter.acquire();

        long totalSlept = slept.stream().mapToLong(Long::longValue).sum();
        assertTrue(totalSlept >= 10_000L, "三次请求累计等待应 ≥ 10000ms，实际 " + totalSlept);
        assertEquals(10_000L, now.get());
    }
}
