package cn.greensmartplanet.gsc.delivery.scheduler;

import cn.greensmartplanet.gsc.common.constant.SystemConstants;
import cn.greensmartplanet.gsc.delivery.service.DeliveryDelayWarningService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 交期延误预警调度器 — 每天早 9 点扫描临期/超期未闭环交付单，通知采购商与供应商
 * <p>
 * ⚠️ 微服务拆分：XXL-JOB 管理台 3.x 协议联调暂缓（用户指示），
 * 定时任务先回退 Spring 原生 @Scheduled（每天 9 点，与原单体一致）。
 * <p>
 * ⚠️ 多实例：{@code @Scheduled} 在每个实例各触发一次。候选单靠
 * {@code NOT EXISTS (delivery_trace.action='delay_warning')} 排除已预警的单，
 * 但「先查后写」在并发下必然出问题 —— 两个实例同时查到同一批候选单，
 * 各自插预警轨迹并给双方发通知，采购商和供应商会收到两遍一样的预警。
 * 因此用分布式锁保证本轮只有一个实例在扫（见 CLAUDE.md §7.2.1）。
 *
 * @author gsc
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DeliveryDelayScheduler {

    /** 预警扫描锁 key：多实例只有一个能跑本轮扫描 */
    private static final String LOCK_KEY = "delivery:delay-warning:scan:lock";

    private final DeliveryDelayWarningService delayWarningService;
    private final StringRedisTemplate stringRedisTemplate;

    /** 每天早 9 点扫描一次（交期前 3 天预警，预警一次不重复） */
    @Scheduled(cron = "0 0 9 * * *")
    public void scanDeliveryDelay() {
        // 多实例互斥：抢不到锁说明别的实例正在扫，跳过本轮
        if (!tryLock()) {
            return;
        }
        try {
            delayWarningService.warnDeliveryDelay();
        } catch (Exception e) {
            log.error("交期延误预警扫描异常", e);
        } finally {
            releaseLock();
        }
    }

    /**
     * 抢扫描锁（Redis setIfAbsent + TTL），多实例互斥。
     * <p>
     * Redis 不可用时保守跳过：本轮不扫不影响正确性（次日 9 点会补），
     * 而重复扫描会让用户收到重复预警 —— 后台兜底任务跳过比双跑安全。
     */
    private boolean tryLock() {
        try {
            Boolean locked = stringRedisTemplate.opsForValue().setIfAbsent(
                    LOCK_KEY, "1", Duration.ofSeconds(SystemConstants.DELIVERY_DELAY_WARNING_LOCK_TTL));
            if (Boolean.TRUE.equals(locked)) {
                return true;
            }
            log.info("交期延误预警：已有实例在扫描，本轮跳过");
            return false;
        } catch (Exception e) {
            log.warn("交期延误预警：抢锁失败，本轮跳过: {}", e.getMessage());
            return false;
        }
    }

    /** 释放扫描锁；失败只记日志，TTL 到点会自动过期 */
    private void releaseLock() {
        try {
            stringRedisTemplate.delete(LOCK_KEY);
        } catch (Exception e) {
            log.warn("交期延误预警：释放锁失败（TTL 到期自动过期）: {}", e.getMessage());
        }
    }
}
