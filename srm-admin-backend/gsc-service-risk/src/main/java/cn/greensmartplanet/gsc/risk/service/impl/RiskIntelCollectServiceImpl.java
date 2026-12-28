package cn.greensmartplanet.gsc.risk.service.impl;

import cn.greensmartplanet.gsc.risk.collector.CollectorBatch;
import cn.greensmartplanet.gsc.risk.collector.RiskEventCollector;
import cn.greensmartplanet.gsc.risk.collector.RssNewsCollector;
import cn.greensmartplanet.gsc.risk.config.RiskIntelProperties;
import cn.greensmartplanet.gsc.risk.config.RiskIntelProperties.RssFeed;
import cn.greensmartplanet.gsc.risk.entity.RiskIntelSource;
import cn.greensmartplanet.gsc.risk.dto.IngestSummary;
import cn.greensmartplanet.gsc.risk.service.RiskIntelCollectService;
import cn.greensmartplanet.gsc.risk.service.RiskIntelIngestService;
import cn.greensmartplanet.gsc.risk.service.RiskIntelSourceService;
import cn.greensmartplanet.gsc.risk.support.RiskIntelAsyncRunner;
import cn.greensmartplanet.gsc.risk.client.RiskIntelHttpClientFactory;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 单源采集编排：分布式锁 → 采集 → 入库 → 回写状态
 * <p>
 * 隔离性（规格 §14「采集失败必须独立降级，不阻塞主链路」）：
 * <ul>
 *   <li>每个源一个 @Scheduled 任务、一个 Redis 锁、一个 HTTP 客户端；</li>
 *   <li>异常在这里被捕获并写入 risk_intel_source.last_error，不向调度线程抛出；</li>
 *   <li>Redis 不可用时保守跳过本轮（下一轮补齐），与仓库既有调度器口径一致。</li>
 * </ul>
 *
 * @author gsc
 */
@Slf4j
@Service
public class RiskIntelCollectServiceImpl implements RiskIntelCollectService {

    /** 采集锁 key 前缀：risk:intel:collect:{sourceCode}:lock */
    private static final String LOCK_KEY_PREFIX = "risk:intel:collect:";
    private static final String LOCK_KEY_SUFFIX = ":lock";
    /**
     * 手动采集的分布式锁 TTL（秒）
     * <p>取 10 分钟：手动触发是「立即拉一次」的兜底动作，比定时任务（15/30/60 分钟）更短，
     * 抢不到锁就等其他实例跑完，避免同一源被多实例同时打。届时锁提前过期会让第二个实例
     * 重复拉取——下一次触发前会自行结束，不会数据错乱（写入幂等）。
     */
    private static final long MANUAL_COLLECT_LOCK_TTL_SECONDS = 600L;

    private final Map<String, RiskEventCollector> collectors;
    private final RiskIntelSourceService sourceService;
    private final RiskIntelIngestService ingestService;
    private final RiskIntelAsyncRunner asyncRunner;
    private final StringRedisTemplate stringRedisTemplate;

    public RiskIntelCollectServiceImpl(List<RiskEventCollector> collectors,
                                       RiskIntelProperties properties,
                                       RiskIntelHttpClientFactory httpClientFactory,
                                       RiskIntelSourceService sourceService,
                                       RiskIntelIngestService ingestService,
                                       RiskIntelAsyncRunner asyncRunner,
                                       StringRedisTemplate stringRedisTemplate) {
        this.sourceService = sourceService;
        this.ingestService = ingestService;
        this.asyncRunner = asyncRunner;
        this.stringRedisTemplate = stringRedisTemplate;

        // Spring 采集器 + 配置驱动的 RSS 新闻采集器。
        // RSS 源之所以在这里批量装配而不是各写一个 @Component：它们逻辑完全相同，
        // 只有 URL 与兜底事件类型不同，按 YAML 的 news-feeds 列表产出即可 ——
        // 以后加一家媒体只是加一段配置，不用改代码。
        List<RiskEventCollector> all = new ArrayList<>(collectors);
        properties.getSources().getNewsFeeds().stream()
                .filter(RssFeed::isEnabled)
                .forEach(feed -> all.add(new RssNewsCollector(feed,
                        httpClientFactory.create(feed.getCode(), feed.getMinIntervalMillis()))));

        // sourceCode -> 采集器（重复编码属于装配错误，启动期直接暴露）
        Map<String, RiskEventCollector> map = new HashMap<>(all.size());
        for (RiskEventCollector collector : all) {
            RiskEventCollector previous = map.put(collector.sourceCode(), collector);
            if (previous != null) {
                throw new IllegalStateException("采集器源编码重复：" + collector.sourceCode());
            }
        }
        this.collectors = Map.copyOf(map);
    }

    /**
     * 采集一个源（含锁、降级、状态回写）。
     *
     * @param sourceCode      源编码
     * @param lockTtlSeconds  锁 TTL，必须小于调度周期且大于单轮最长耗时
     */
    @Override
    public void collect(String sourceCode, long lockTtlSeconds) {
        String lockKey = LOCK_KEY_PREFIX + sourceCode + LOCK_KEY_SUFFIX;

        // 1. 多实例互斥：同一源每轮只有一个实例真正打第三方源
        if (!tryLock(lockKey, lockTtlSeconds)) {
            return;
        }

        RiskIntelSource source = null;
        long startedAt = System.currentTimeMillis();
        try {
            // 2. 取源配置（未初始化/已禁用则跳过）
            source = sourceService.findEnabled(sourceCode);
            if (source == null) {
                return;
            }
            RiskEventCollector collector = collectors.get(sourceCode);
            if (collector == null) {
                log.error("[风险采集][{}] 未找到对应采集器，检查 Spring 装配", sourceCode);
                return;
            }

            // 3. 采集：游标由上一轮失败/成功回写，快照式源传 null 即可
            CollectorBatch batch = collector.collect(source.getLastCursor());

            // 4. 入库（幂等 + SimHash 合并）
            IngestSummary summary = ingestService.ingest(source, batch.events());

            // 5. 回写成功状态与游标。
            //    ⚠️ 被单轮上限截断时不能推进游标：否则下一轮会跳过剩余增量
            //    （Federal Register 按日期下界查询，会永久漏数据）。保留旧游标等下一轮补齐。
            String nextCursor = batch.truncated() ? source.getLastCursor() : batch.cursor();
            sourceService.markSuccess(source, nextCursor);

            log.info("[风险采集][{}] 完成：{}，游标={}，truncated={}，耗时={}ms",
                    sourceCode, summary.describe(), nextCursor, batch.truncated(),
                    System.currentTimeMillis() - startedAt);
        } catch (Exception e) {
            // 6. 失败隔离：只影响本源的 last_error，其它源照常按各自周期运行
            log.error("[风险采集][{}] 失败（不影响其它源）：{}", sourceCode, e.getMessage(), e);
            if (source != null) {
                try {
                    sourceService.markFailure(source, e.getMessage());
                } catch (Exception stateError) {
                    log.warn("[风险采集][{}] 失败状态回写异常：{}", sourceCode, stateError.getMessage());
                }
            }
        } finally {
            releaseLock(lockKey);
        }
    }

    /**
     * 手动触发：逐个已装配的源执行一轮采集
     * <p>
     * 供超管「立即采集」按钮使用。调用方必须异步化 —— 多个源顺序采一轮可能耗时数十秒，
     * 同步执行会打穿网关 response-timeout。本方法自身仍是同步阻塞的。
     * <p>
     * 多实例安全：每个源在 {@link #collect} 内部各抢一把 Redis 锁，别的实例正在跑的源会被跳过，
     * 不会出现多实例同时打同一个第三方源。单个源失败不影响后续源（异常在 collect 内已隔离）。
     *
     * @param lockTtlSeconds 锁 TTL，必须大于单轮最长耗时
     */
    @Override
    public void collectAll(long lockTtlSeconds) {
        // 按采集器装配顺序遍历；Map.copyOf 不保证顺序，但对「全量触发」无影响
        for (String sourceCode : collectors.keySet()) {
            collect(sourceCode, lockTtlSeconds);
        }
    }

    /**
     * 手动触发一轮采集（全部启用源，异步执行，立即返回）
     * <p>
     * <b>为什么用 @Async 而不是 MQ</b>：手动采集是「立即拉一次」的旁路兜底动作——
     * 丢了也不影响数据完整性（定时任务 15/30/60 分钟一轮会自然补齐）、不跨服务解耦、
     * 不需要重试与死信；且每个源在 {@link #collect} 内部仍有 Redis 锁互斥，
     * 多实例并发触发时只有抢到锁的实例真正打第三方源。
     */
    @Override
    public void triggerCollect() {
        // 交给框架统一线程池，避免同步执行打穿网关 response-timeout（CLAUDE.md §7.0）
        asyncRunner.run(() -> {
            try {
                collectAll(MANUAL_COLLECT_LOCK_TTL_SECONDS);
            } catch (Exception e) {
                // @Async 内异常不会回到调用方，必须自己兜住并留痕（CLAUDE.md §7.0）
                log.error("[风险采集][手动触发] 执行失败，等待下一轮定时任务补齐", e);
            }
        });
    }

    /**
     * 抢采集锁（Redis setIfAbsent + TTL）。
     * <p>Redis 不可用时保守跳过：宁可本轮不采（下轮会补），也不要多实例同时打同一个源。
     */
    private boolean tryLock(String lockKey, long ttlSeconds) {
        try {
            Boolean locked = stringRedisTemplate.opsForValue()
                    .setIfAbsent(lockKey, "1", Duration.ofSeconds(ttlSeconds));
            if (Boolean.TRUE.equals(locked)) {
                return true;
            }
            log.info("[风险采集] {} 已有实例在采集，本轮跳过", lockKey);
            return false;
        } catch (Exception e) {
            log.warn("[风险采集] {} 抢锁失败，本轮跳过：{}", lockKey, e.getMessage());
            return false;
        }
    }

    /** 释放采集锁；失败只记日志，TTL 到点自动过期 */
    private void releaseLock(String lockKey) {
        try {
            stringRedisTemplate.delete(lockKey);
        } catch (Exception e) {
            log.warn("[风险采集] {} 释放锁失败（TTL 到期自动过期）：{}", lockKey, e.getMessage());
        }
    }
}
