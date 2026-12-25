package cn.greensmartplanet.gsc.risk.support;

import java.util.function.LongConsumer;
import java.util.function.LongSupplier;

/**
 * 单源最小请求间隔限频器（线程安全）
 * <p>
 * 规格 §14「每个源 1 请求 / 5–10 秒」的落地实现：同一采集器的任意两次 HTTP 请求
 * （包含失败重试）之间至少间隔 {@code intervalMillis}，不足则阻塞等待。
 * <p>
 * 多实例说明：限频器是进程内状态，只保护「本实例」不超频；
 * 跨实例的互斥由调度器持有的 Redis 分布式锁保证（同一源每轮只有一个实例采集），
 * 两者叠加后第三方源看到的真实请求频率 = 1 请求 / min-interval。
 * <p>
 * 时钟与休眠可注入，单测不需要真的 sleep。
 *
 * @author gsc
 */
public class MinIntervalRateLimiter {

    private final long intervalMillis;
    private final LongSupplier clock;
    private final LongConsumer sleeper;

    /** 上次拿到许可的时间戳；Long.MIN_VALUE/4 是「从未请求过」的哨兵，避免溢出 */
    private long lastPermitAt = Long.MIN_VALUE / 4;

    public MinIntervalRateLimiter(long intervalMillis) {
        this(intervalMillis, System::currentTimeMillis, Sleeps::sleep);
    }

    public MinIntervalRateLimiter(long intervalMillis, LongSupplier clock, LongConsumer sleeper) {
        this.intervalMillis = Math.max(intervalMillis, 0L);
        this.clock = clock;
        this.sleeper = sleeper;
    }

    /**
     * 取一次请求许可：距上次许可不足间隔时阻塞补足。
     * <p>synchronized 保证同一采集器串行取号（采集器本身是单线程顺序调用，这里只是兜底）。
     */
    public synchronized void acquire() {
        long now = clock.getAsLong();
        long waitMillis = lastPermitAt + intervalMillis - now;
        if (waitMillis > 0) {
            sleeper.accept(waitMillis);
            now += waitMillis;
        }
        lastPermitAt = now;
    }

    /** 配置的最小间隔（供日志/断言） */
    public long getIntervalMillis() {
        return intervalMillis;
    }
}
