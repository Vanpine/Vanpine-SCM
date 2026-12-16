package cn.greensmartplanet.gsc.risk.scheduler;

import cn.greensmartplanet.gsc.common.constant.SystemConstants;
import cn.greensmartplanet.gsc.risk.collector.FederalRegisterCollector;
import cn.greensmartplanet.gsc.risk.collector.GdacsRssCollector;
import cn.greensmartplanet.gsc.risk.collector.GdeltDocCollector;
import cn.greensmartplanet.gsc.risk.collector.OfacSdnCollector;
import cn.greensmartplanet.gsc.risk.collector.OpenSanctionsCollector;
import cn.greensmartplanet.gsc.risk.collector.UnSanctionsCollector;
import cn.greensmartplanet.gsc.risk.service.RiskIntelCollectService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 地缘情报采集调度器 —— 六个源各自独立周期、独立锁、独立失败降级
 * <p>
 * 调度周期对齐规格 §8：
 * <ul>
 *   <li>新闻事件（GDELT）：15 分钟；</li>
 *   <li>天气/灾害（GDACS）：15 分钟；</li>
 *   <li>政策（Federal Register）：30 分钟；</li>
 *   <li>制裁名单（OFAC / OpenSanctions / UN）：60 分钟（名单每日更新，60 分钟已足够，且都在规格 15–60 分钟区间内）。</li>
 * </ul>
 * ⚠️ 多实例：每个任务先抢 Redis 锁（TTL = 周期 - 1 分钟），抢不到直接跳过本轮；
 * 调度线程池大小已在 application.yml 配为 6，任一源阻塞不会拖住其它源。
 *
 * @author gsc
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RiskIntelCollectScheduler {

    private final RiskIntelCollectService collectService;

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

    /** OFAC SDN 名单：每小时（全量快照 + 幂等增量，限频 1 请求/10 秒） */
    @Scheduled(cron = "20 0 * * * *")
    public void collectOfac() {
        collectService.collect(OfacSdnCollector.SOURCE_CODE, SystemConstants.RISK_INTEL_OFAC_LOCK_TTL);
    }

    /** OpenSanctions 数据集：每小时（版本未变只读 7KB 索引，不下载全量 CSV） */
    @Scheduled(cron = "25 0 * * * *")
    public void collectOpenSanctions() {
        collectService.collect(OpenSanctionsCollector.SOURCE_CODE,
                SystemConstants.RISK_INTEL_OPENSANCTIONS_LOCK_TTL);
    }

    /** 联合国安理会名单：每小时 */
    @Scheduled(cron = "30 0 * * * *")
    public void collectUn() {
        collectService.collect(UnSanctionsCollector.SOURCE_CODE, SystemConstants.RISK_INTEL_UN_LOCK_TTL);
    }
}
