package cn.greensmartplanet.gsc.risk.scheduler;

import cn.greensmartplanet.gsc.common.constant.SystemConstants;
import cn.greensmartplanet.gsc.risk.collector.FederalRegisterCollector;
import cn.greensmartplanet.gsc.risk.collector.GdacsRssCollector;
import cn.greensmartplanet.gsc.risk.collector.GdeltDocCollector;
import cn.greensmartplanet.gsc.risk.config.RiskIntelProperties;
import cn.greensmartplanet.gsc.risk.config.RiskIntelProperties.RssFeed;
import cn.greensmartplanet.gsc.risk.service.RiskIntelCollectService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 地缘情报采集调度器 —— 每个源独立周期、独立锁、独立失败降级
 * <p>
 * 当前在采的源（制裁名单类已下线：{@code risk_intel_event} 是事件流，不适合装名单条目；
 * 名单筛查由平台域「制裁名单库」承担，那边有 7.6 万条带别名的全量数据）：
 * <ul>
 *   <li>新闻（GDELT）：15 分钟；</li>
 *   <li>航运/供应链 RSS（gCaptain / Supply Chain Dive / Hellenic Shipping）：15 分钟；</li>
 *   <li>天气/灾害（GDACS）：15 分钟；</li>
 *   <li>政策（Federal Register）：30 分钟。</li>
 * </ul>
 * ⚠️ 多实例：每个任务先抢 Redis 锁（TTL = 周期 - 1 分钟），抢不到直接跳过本轮；
 * 调度线程池大小已在 application.yml 配置，任一源阻塞不会拖住其它源。
 *
 * @author gsc
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RiskIntelCollectScheduler {

    private final RiskIntelCollectService collectService;
    private final RiskIntelProperties properties;

    /** GDELT 全球新闻：每 15 分钟（限频 1 请求/5 秒，单轮仅 1 次请求） */
    @Scheduled(cron = "0 */15 * * * *")
    public void collectGdelt() {
        collectService.collect(GdeltDocCollector.SOURCE_CODE, SystemConstants.RISK_INTEL_GDELT_LOCK_TTL);
    }

    /** GDACS 灾害预警：每 15 分钟，与 GDELT 错开 5 分钟起点，避免同时抢占网络/线程 */
    @Scheduled(cron = "5 */15 * * * *")
    public void collectGdacs() {
        collectService.collect(GdacsRssCollector.SOURCE_CODE, SystemConstants.RISK_INTEL_GDACS_LOCK_TTL);
    }

    /** 美国联邦公报：每 30 分钟（限频 1 请求/10 秒） */
    @Scheduled(cron = "10 */30 * * * *")
    public void collectFederalRegister() {
        collectService.collect(FederalRegisterCollector.SOURCE_CODE,
                SystemConstants.RISK_INTEL_FEDERAL_REGISTER_LOCK_TTL);
    }

    /**
     * RSS 新闻源（gCaptain / Supply Chain Dive / Hellenic Shipping）：每 15 分钟，错开 10 分钟起点。
     * <p>
     * 三个源在同一个任务里顺序采 —— 它们的量级都是十几到二十条、单次 1~3 秒，
     * 不需要各自占一个调度线程；每个源在 collectService 内部仍有独立的 Redis 锁与限频，
     * 且单源异常会被捕获并写 {@code last_error}，不会中断后面的源。
     * <p>
     * 之所以用配置驱动的循环而不是三个 {@code @Scheduled} 方法：源清单在 YAML 里，
     * 加一家媒体不应该要改调度器代码。
     */
    @Scheduled(cron = "10 */15 * * * *")
    public void collectNewsFeeds() {
        properties.getSources().getNewsFeeds().stream()
                .filter(RssFeed::isEnabled)
                .forEach(feed -> collectService.collect(feed.getCode(), SystemConstants.RISK_INTEL_NEWS_LOCK_TTL));
    }
}
