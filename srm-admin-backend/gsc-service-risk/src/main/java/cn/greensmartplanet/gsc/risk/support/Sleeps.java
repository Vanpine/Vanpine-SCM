package cn.greensmartplanet.gsc.risk.support;

/**
 * 休眠助手 —— 把受检的 {@link InterruptedException} 收敛为运行时异常
 * <p>
 * 限频等待与退避重试都通过 {@link java.util.function.LongConsumer} 注入休眠实现，
 * 试用生产实现时会遇到受检异常；这里统一处理：中断时恢复中断标记并终止本轮采集
 * （应用停机时不该继续打第三方源）。
 *
 * @author gsc
 */
public final class Sleeps {

    private Sleeps() {
    }

    /**
     * 休眠指定毫秒。
     *
     * @param millis 休眠时长（≤0 直接返回）
     * @throws IllegalStateException 线程被中断
     */
    public static void sleep(long millis) {
        if (millis <= 0) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("采集线程被中断，终止本轮采集", e);
        }
    }
}
