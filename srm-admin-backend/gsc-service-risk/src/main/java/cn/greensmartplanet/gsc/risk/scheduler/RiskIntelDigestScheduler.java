package cn.greensmartplanet.gsc.risk.scheduler;

import cn.greensmartplanet.gsc.common.constant.SystemConstants;
import cn.greensmartplanet.gsc.risk.service.RiskIntelDigestService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDate;

/**
 * 地缘风险日报调度器 —— 每日 08:30 生成前一天的汇总（规格 §14）
 * <p>
 * ⚠️ 多实例：先抢 Redis 锁，抢不到说明其它实例已在生成，本轮跳过；
 * 日报生成是幂等的（upsert），即使重复执行也只覆盖同一行。
 *
 * @author gsc
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RiskIntelDigestScheduler {

    /** 日报生成锁：多实例只有一个实例执行 */
    private static final String LOCK_KEY = "risk:intel:digest:lock";

    private final RiskIntelDigestService digestService;
    private final StringRedisTemplate stringRedisTemplate;

    /**
     * 每日 08:30 生成上一自然日日报（避开采集高峰；规格 §14 明确 08:30）
     */
    @Scheduled(cron = "0 30 8 * * *")
    public void generateDailyDigest() {
        if (!tryLock()) {
            return;
        }
        try {
            digestService.generateDaily(LocalDate.now().minusDays(1));
        } catch (Exception e) {
            log.error("[日报] 生成失败", e);
        } finally {
            releaseLock();
        }
    }

    /** 抢日报锁；Redis 不可用时保守跳过（次日的日报会覆盖，不阻塞其它流程） */
    private boolean tryLock() {
        try {
            Boolean locked = stringRedisTemplate.opsForValue()
                    .setIfAbsent(LOCK_KEY, "1", Duration.ofSeconds(SystemConstants.RISK_INTEL_DIGEST_LOCK_TTL));
            if (Boolean.TRUE.equals(locked)) {
                return true;
            }
            log.info("[日报] 已有实例在生成，本轮跳过");
            return false;
        } catch (Exception e) {
            log.warn("[日报] 抢锁失败，本轮跳过：{}", e.getMessage());
            return false;
        }
    }

    /** 释放日报锁；失败只记日志，TTL 到点自动过期 */
    private void releaseLock() {
        try {
            stringRedisTemplate.delete(LOCK_KEY);
        } catch (Exception e) {
            log.warn("[日报] 释放锁失败（TTL 到期自动过期）：{}", e.getMessage());
        }
    }
}
