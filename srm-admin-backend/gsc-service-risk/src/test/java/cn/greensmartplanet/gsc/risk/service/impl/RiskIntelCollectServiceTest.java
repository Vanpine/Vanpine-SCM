package cn.greensmartplanet.gsc.risk.service.impl;

import cn.greensmartplanet.gsc.risk.collector.CollectedEvent;
import cn.greensmartplanet.gsc.risk.collector.CollectorBatch;
import cn.greensmartplanet.gsc.risk.collector.RiskEventCollector;
import cn.greensmartplanet.gsc.risk.config.RiskIntelProperties;
import cn.greensmartplanet.gsc.risk.entity.RiskIntelSource;
import cn.greensmartplanet.gsc.risk.dto.IngestSummary;
import cn.greensmartplanet.gsc.risk.service.RiskIntelCollectService;
import cn.greensmartplanet.gsc.risk.service.RiskIntelIngestService;
import cn.greensmartplanet.gsc.risk.service.RiskIntelSourceService;
import cn.greensmartplanet.gsc.risk.support.RiskIntelAsyncRunner;
import cn.greensmartplanet.gsc.risk.client.RiskIntelHttpClientFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 单源采集编排：锁互斥、失败隔离、状态回写
 */
@ExtendWith(MockitoExtension.class)
class RiskIntelCollectServiceTest {

    @Mock
    private StringRedisTemplate stringRedisTemplate;
    @Mock
    private ValueOperations<String, String> valueOps;
    @Mock
    private RiskIntelSourceService sourceService;
    @Mock
    private RiskIntelIngestService ingestService;
    @Mock
    private RiskIntelProperties properties;
    @Mock
    private RiskIntelHttpClientFactory httpClientFactory;
    @Mock
    private RiskIntelAsyncRunner asyncRunner;

    private RiskEventCollector collector;
    private RiskIntelCollectService collectService;

    @BeforeEach
    void setUp() {
        // 构造器会遍历 news-feeds 装配 RSS 采集器，这里给一个空列表避免 NPE
        when(properties.getSources()).thenReturn(new RiskIntelProperties.Sources());
        collector = mock(RiskEventCollector.class);
        when(collector.sourceCode()).thenReturn("gdelt");
        collectService = new RiskIntelCollectServiceImpl(
                List.of(collector), properties, httpClientFactory, sourceService, ingestService,
                asyncRunner, stringRedisTemplate);
    }

    @Test
    @DisplayName("抢到锁：采集 → 入库 → 回写游标 → 释放锁")
    void collect_lockAcquired_fullFlow() throws Exception {
        stubLock(true);
        RiskIntelSource source = source("cursor-1");
        when(sourceService.findEnabled("gdelt")).thenReturn(source);
        when(collector.collect("cursor-1")).thenReturn(
                new CollectorBatch(List.of(sampleEvent()), 1, "cursor-2", false));
        when(ingestService.ingest(eq(source), anyList())).thenReturn(new IngestSummary(1, 1, 1, 0, 0));

        collectService.collect("gdelt", 840L);

        verify(ingestService).ingest(eq(source), anyList());
        verify(sourceService).markSuccess(source, "cursor-2");
        verify(sourceService, never()).markFailure(any(), anyString());
        verify(stringRedisTemplate).delete("risk:intel:collect:gdelt:lock");
    }

    @Test
    @DisplayName("抢不到锁：直接跳过，不碰源与入库")
    void collect_lockHeld_skips() {
        stubLock(false);

        collectService.collect("gdelt", 840L);

        verifyNoInteractions(sourceService, ingestService);
    }

    @Test
    @DisplayName("Redis 不可用：保守跳过本轮")
    void collect_redisDown_skips() {
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.setIfAbsent(anyString(), any(), any(Duration.class)))
                .thenThrow(new RedisConnectionFailureException("redis down"));

        collectService.collect("gdelt", 840L);

        verifyNoInteractions(sourceService, ingestService);
    }

    @Test
    @DisplayName("采集抛异常：只记本源失败，不抛出、不写库，锁照常释放")
    void collect_collectorFails_isolated() throws Exception {
        stubLock(true);
        RiskIntelSource source = source(null);
        when(sourceService.findEnabled("gdelt")).thenReturn(source);
        when(collector.collect(null)).thenThrow(new RuntimeException("upstream 503"));

        collectService.collect("gdelt", 840L);

        verify(sourceService).markFailure(eq(source), eq("upstream 503"));
        verify(ingestService, never()).ingest(any(), anyList());
        verify(stringRedisTemplate).delete("risk:intel:collect:gdelt:lock");
    }

    @Test
    @DisplayName("单轮被上限截断：不推进游标，下一轮继续补剩余增量")
    void collect_truncated_keepsPreviousCursor() throws Exception {
        stubLock(true);
        RiskIntelSource source = source("cursor-1");
        when(sourceService.findEnabled("gdelt")).thenReturn(source);
        when(collector.collect("cursor-1")).thenReturn(
                new CollectorBatch(List.of(sampleEvent()), 0, "cursor-2", true));
        when(ingestService.ingest(eq(source), anyList())).thenReturn(new IngestSummary(1, 0, 1, 0, 0));

        collectService.collect("gdelt", 840L);

        verify(sourceService).markSuccess(source, "cursor-1");
    }

    @Test
    @DisplayName("源未初始化/已禁用：跳过本轮")
    void collect_sourceDisabled_skips() {
        stubLock(true);
        when(sourceService.findEnabled("gdelt")).thenReturn(null);

        collectService.collect("gdelt", 840L);

        verify(ingestService, never()).ingest(any(), anyList());
        verify(stringRedisTemplate).delete("risk:intel:collect:gdelt:lock");
    }

    @Test
    @DisplayName("采集器重复注册：启动期直接失败")
    void constructor_duplicateSourceCode_fails() {
        RiskEventCollector duplicate = mock(RiskEventCollector.class);
        when(duplicate.sourceCode()).thenReturn("gdelt");

        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> new RiskIntelCollectServiceImpl(List.of(collector, duplicate),
                        properties, httpClientFactory, sourceService, ingestService,
                        asyncRunner, stringRedisTemplate));
    }

    @Test
    @DisplayName("失败状态回写本身异常：不影响锁释放与其它源")
    void collect_markFailureFails_swallowed() throws Exception {
        stubLock(true);
        RiskIntelSource source = source(null);
        when(sourceService.findEnabled("gdelt")).thenReturn(source);
        when(collector.collect(null)).thenThrow(new RuntimeException("boom"));
        org.mockito.Mockito.doThrow(new RuntimeException("db down"))
                .when(sourceService).markFailure(any(), anyString());

        collectService.collect("gdelt", 840L);

        verify(stringRedisTemplate).delete("risk:intel:collect:gdelt:lock");
    }

    // ==================== 夹具 ====================

    private void stubLock(boolean acquired) {
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.setIfAbsent(anyString(), any(), any(Duration.class))).thenReturn(acquired);
    }

    private static RiskIntelSource source(String cursor) {
        return RiskIntelSource.builder()
                .id(1L).sourceCode("gdelt").enabled(1).lastCursor(cursor).build();
    }

    private static CollectedEvent sampleEvent() {
        return CollectedEvent.builder()
                .externalId("https://example.com/a").title("t").url("https://example.com/a")
                .severity(50).build();
    }
}
