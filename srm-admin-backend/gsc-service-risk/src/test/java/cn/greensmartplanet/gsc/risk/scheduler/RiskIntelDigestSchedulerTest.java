package cn.greensmartplanet.gsc.risk.scheduler;

import cn.greensmartplanet.gsc.risk.service.RiskIntelDigestService;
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
import java.time.LocalDate;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 日报调度：多实例互斥 + 异常不外抛
 */
@ExtendWith(MockitoExtension.class)
class RiskIntelDigestSchedulerTest {

    @Mock
    private RiskIntelDigestService digestService;
    @Mock
    private StringRedisTemplate stringRedisTemplate;
    @Mock
    private ValueOperations<String, String> valueOps;

    @InjectMocks
    private RiskIntelDigestScheduler scheduler;

    @BeforeEach
    void stubRedis() {
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOps);
    }

    @Test
    @DisplayName("抢到锁：生成前一天的日报")
    void generate_lockAcquired_runs() {
        when(valueOps.setIfAbsent(anyString(), any(), any(Duration.class))).thenReturn(true);

        scheduler.generateDailyDigest();

        verify(digestService).generateDaily(LocalDate.now().minusDays(1));
        verify(stringRedisTemplate).delete("risk:intel:digest:lock");
    }

    @Test
    @DisplayName("抢不到锁：跳过本轮")
    void generate_lockHeld_skips() {
        when(valueOps.setIfAbsent(anyString(), any(), any(Duration.class))).thenReturn(false);

        scheduler.generateDailyDigest();

        verify(digestService, never()).generateDaily(any());
    }

    @Test
    @DisplayName("Redis 不可用：保守跳过")
    void generate_redisDown_skips() {
        when(valueOps.setIfAbsent(anyString(), any(), any(Duration.class)))
                .thenThrow(new RedisConnectionFailureException("redis down"));

        scheduler.generateDailyDigest();

        verify(digestService, never()).generateDaily(any());
    }

    @Test
    @DisplayName("生成异常：不外抛（调度线程继续），锁照常释放")
    void generate_serviceThrows_swallowed() {
        when(valueOps.setIfAbsent(anyString(), any(), any(Duration.class))).thenReturn(true);
        doThrow(new RuntimeException("db down")).when(digestService).generateDaily(any());

        scheduler.generateDailyDigest();

        verify(stringRedisTemplate).delete("risk:intel:digest:lock");
    }
}
