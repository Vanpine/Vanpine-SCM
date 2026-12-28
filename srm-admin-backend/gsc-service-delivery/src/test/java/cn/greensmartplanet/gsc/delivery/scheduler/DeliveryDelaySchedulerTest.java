package cn.greensmartplanet.gsc.delivery.scheduler;

import cn.greensmartplanet.gsc.delivery.service.DeliveryDelayWarningService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 多实例互斥：交期延误预警每天每实例都触发一次，只有抢到 Redis 锁的实例执行扫描。
 * <p>
 * 回归背景（2026-12-26）：原实现没有锁。候选单靠
 * {@code NOT EXISTS (delivery_trace.action='delay_warning')} 排除已预警事件，
 * 这是「先查后写」，两个实例同时扫到同一批单就会各发一遍预警通知 ——
 * 采购商和供应商都会收到重复消息。
 */
@ExtendWith(MockitoExtension.class)
class DeliveryDelaySchedulerTest {

    @Mock
    private DeliveryDelayWarningService delayWarningService;
    @Mock
    private StringRedisTemplate stringRedisTemplate;
    @Mock
    private ValueOperations<String, String> valueOps;

    @InjectMocks
    private DeliveryDelayScheduler scheduler;

    @BeforeEach
    void stubRedis() {
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOps);
    }

    @Test
    @DisplayName("抢到锁：执行预警扫描，结束后释放锁")
    void scan_lockAcquired_runsAndReleases() {
        when(valueOps.setIfAbsent(anyString(), any(), any(Duration.class))).thenReturn(true);

        scheduler.scanDeliveryDelay();

        verify(delayWarningService).warnDeliveryDelay();
        verify(stringRedisTemplate).delete("delivery:delay-warning:scan:lock");
    }

    @Test
    @DisplayName("抢不到锁：跳过本轮，不发重复预警")
    void scan_lockHeld_skips() {
        when(valueOps.setIfAbsent(anyString(), any(), any(Duration.class))).thenReturn(false);

        scheduler.scanDeliveryDelay();

        verify(delayWarningService, never()).warnDeliveryDelay();
        verify(stringRedisTemplate, never()).delete(anyString());
    }

    @Test
    @DisplayName("Redis 不可用：保守跳过，不能因为抢不到锁就扫成双份")
    void scan_redisDown_skips() {
        when(valueOps.setIfAbsent(anyString(), any(), any(Duration.class)))
                .thenThrow(new RedisConnectionFailureException("redis down"));

        scheduler.scanDeliveryDelay(); // 不抛即通过

        verify(delayWarningService, never()).warnDeliveryDelay();
    }

    @Test
    @DisplayName("扫描抛异常：仍要释放锁，不能让该任务卡到 TTL 过期")
    void scan_throws_stillReleasesLock() {
        when(valueOps.setIfAbsent(anyString(), any(), any(Duration.class))).thenReturn(true);
        org.mockito.Mockito.doThrow(new IllegalStateException("boom"))
                .when(delayWarningService).warnDeliveryDelay();

        scheduler.scanDeliveryDelay(); // 异常被调度器吞掉，不向外抛

        verify(stringRedisTemplate).delete("delivery:delay-warning:scan:lock");
    }
}
