package cn.greensmartplanet.gsc.risk.service;

/**
 * 地缘情报采集编排：分布式锁 → 采集 → 入库 → 回写状态
 *
 * @author gsc
 */
public interface RiskIntelCollectService {

    /**
     * 采集一个源（含锁、降级、状态回写）。
     *
     * @param sourceCode     源编码
     * @param lockTtlSeconds 锁 TTL，必须小于调度周期且大于单轮最长耗时
     */
    void collect(String sourceCode, long lockTtlSeconds);

    /**
     * 手动触发：逐个已装配的源执行一轮采集（同步阻塞，供异步调用方包装）
     *
     * @param lockTtlSeconds 锁 TTL，必须大于单轮最长耗时
     */
    void collectAll(long lockTtlSeconds);

    /**
     * 手动触发一轮采集（全部启用源，异步执行，立即返回）
     */
    void triggerCollect();
}
