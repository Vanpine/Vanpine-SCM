package cn.greensmartplanet.gsc.risk.ingest;

import cn.greensmartplanet.gsc.risk.collector.CollectedEvent;
import cn.greensmartplanet.gsc.risk.config.RiskIntelProperties;
import cn.greensmartplanet.gsc.risk.entity.RiskIntelEvent;
import cn.greensmartplanet.gsc.risk.entity.RiskIntelSource;
import cn.greensmartplanet.gsc.risk.enums.RiskEventType;
import cn.greensmartplanet.gsc.risk.ingest.impl.RiskIntelIngestServiceImpl;
import cn.greensmartplanet.gsc.risk.mapper.RiskIntelEventMapper;
import cn.greensmartplanet.gsc.risk.support.SimHash;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 入库幂等与 SimHash 合并（Mapper 用 Mockito 替身，不依赖数据库）
 */
@ExtendWith(MockitoExtension.class)
class RiskIntelIngestServiceImplTest {

    @Mock
    private RiskIntelEventMapper eventMapper;

    private final RiskIntelProperties properties = new RiskIntelProperties();
    private final ObjectMapper objectMapper = new ObjectMapper();
    private RiskIntelIngestServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new RiskIntelIngestServiceImpl(eventMapper, properties, objectMapper);
    }

    @Test
    @DisplayName("正常入库：计算指纹、落 RAW、回填发布时间、JSON 字段序列化")
    void ingest_validEvents_insertedAsRaw() {
        when(eventMapper.selectRecentForDedup(any(), any(), anyInt())).thenReturn(List.of());
        when(eventMapper.insertIgnoreBatch(anyList())).thenAnswer(invocation -> ((List<?>) invocation.getArgument(0)).size());

        IngestSummary summary = service.ingest(source(), List.of(
                event("https://example.com/a", "US announces new export control rules")));

        assertEquals(new IngestSummary(1, 0, 1, 0, 0), summary);
        RiskIntelEvent saved = captured(1).get(0);
        assertEquals("RAW", saved.getStatus());
        assertEquals(16, saved.getDedupHash().length(), "SimHash 指纹应为 16 位十六进制");
        assertEquals("EXPORT_CONTROL", saved.getEventType());
        assertEquals(0L, saved.getTenantId());
        assertNotNull(saved.getId(), "必须由雪花算法生成主键");
        assertNotNull(saved.getPublishedAt(), "源未给发布时间时应回填采集时间");
        assertNotNull(saved.getFetchedAt());
        assertEquals("[\"CN\"]", saved.getCountries());
        assertEquals("[\"MOFCOM\"]", saved.getActors());
        assertNull(saved.getMergedIntoId());
    }

    @Test
    @DisplayName("非法事件（缺原文链接）：丢弃，不写库")
    void ingest_invalidEvents_skipped() {
        IngestSummary summary = service.ingest(source(), List.of(
                event("", "no link"),
                event("ftp://example.com/x", "not http"),
                CollectedEvent.builder().externalId("x").title("no url").url(null).severity(1).build()));

        assertEquals(new IngestSummary(3, 3, 0, 0, 0), summary);
        verifyNoInteractions(eventMapper);
    }

    @Test
    @DisplayName("唯一键幂等：数据库挡掉的重复计入 duplicate，不算失败")
    void ingest_duplicateByUniqueKey_countedSeparately() {
        when(eventMapper.selectRecentForDedup(any(), any(), anyInt())).thenReturn(List.of());
        when(eventMapper.insertIgnoreBatch(anyList())).thenReturn(0);

        IngestSummary summary = service.ingest(source(), List.of(
                event("https://example.com/a", "title a"),
                event("https://example.com/b", "title b")));

        assertEquals(0, summary.inserted(), "数据库挡掉的情况下没有真实新增行");
        assertEquals(2, summary.duplicate(), "被唯一键挡掉的条数应单独计数");
    }

    @Test
    @DisplayName("SimHash 合并：24 小时窗口内相似事件标为 MERGED 并指向主事件")
    void ingest_similarEventWithinWindow_merged() {
        String title = "US announces new export control rules on advanced chips";
        String hashHex = SimHash.toHex(SimHash.fingerprint(title));
        RiskIntelEvent primary = RiskIntelEvent.builder()
                .id(9001L).sourceId(2L).dedupHash(hashHex).eventType("EXPORT_CONTROL").build();

        when(eventMapper.selectRecentForDedup(any(), any(), anyInt())).thenReturn(List.of(primary));
        when(eventMapper.insertIgnoreBatch(anyList())).thenAnswer(invocation -> ((List<?>) invocation.getArgument(0)).size());

        IngestSummary summary = service.ingest(source(), List.of(
                event("https://example-b.com/dup", title)));

        assertEquals(1, summary.merged());
        RiskIntelEvent saved = captured(1).get(0);
        assertEquals("MERGED", saved.getStatus());
        assertEquals(9001L, saved.getMergedIntoId());
    }

    @Test
    @DisplayName("同源同轮的相似标题：不合并 —— 同源重复已由 external_id 幂等挡掉，按标题合并会误伤")
    void ingest_similarWithinSameBatch_notMerged() {
        when(eventMapper.selectRecentForDedup(any(), any(), anyInt())).thenReturn(List.of());
        when(eventMapper.insertIgnoreBatch(anyList())).thenAnswer(invocation -> ((List<?>) invocation.getArgument(0)).size());

        IngestSummary summary = service.ingest(source(), List.of(
                event("https://example.com/a", "Tropical cyclone red alert in the Bay of Bengal"),
                event("https://example.com/b", "Tropical cyclone red alert in Bay of Bengal")));

        assertEquals(0, summary.merged(), "同源同轮不应按标题相似度合并");
        assertEquals(2, summary.inserted(), "两条都应作为独立事件落库");
        captured(1).forEach(saved -> assertEquals("RAW", saved.getStatus()));
    }

    @Test
    @DisplayName("制裁名单类源：不做相似合并（名单条目是登记项，不能按名称相似并成一条）")
    void ingest_sanctionSource_noSimilarMerge() {
        when(eventMapper.insertIgnoreBatch(anyList())).thenAnswer(
                invocation -> ((List<?>) invocation.getArgument(0)).size());
        RiskIntelSource sanctionsSource = RiskIntelSource.builder()
                .id(4L).sourceCode("ofac").sourceType("SANCTION").build();

        IngestSummary summary = service.ingest(sanctionsSource, List.of(
                event("https://example.com/vessel-a", "VESSEL ONE"),
                event("https://example.com/vessel-b", "VESSEL ONE LTD")));

        assertEquals(0, summary.merged(), "制裁名单不允许按名称相似合并");
        assertEquals(2, summary.inserted());
        verify(eventMapper, never()).selectRecentForDedup(any(), any(), anyInt());
        assertEquals("RAW", captured(1).get(0).getStatus());
        assertEquals("RAW", captured(1).get(1).getStatus());
    }

    @Test
    @DisplayName("超过 500 条：分批写入（控制单条 SQL 体积）")
    void ingest_largeBatch_chunked() {
        when(eventMapper.selectRecentForDedup(any(), any(), anyInt())).thenReturn(List.of());
        when(eventMapper.insertIgnoreBatch(anyList())).thenAnswer(invocation -> ((List<?>) invocation.getArgument(0)).size());

        List<CollectedEvent> events = new ArrayList<>();
        for (int i = 0; i < 501; i++) {
            events.add(event("https://example.com/" + i, "event number " + i));
        }

        IngestSummary summary = service.ingest(source(), events);

        assertEquals(501, summary.inserted());
        verify(eventMapper, times(2)).insertIgnoreBatch(anyList());
    }

    @Test
    @DisplayName("字段收敛：严重度 0-100、置信度 0-1、超长 external_id 转 SHA-256")
    void ingest_clampsAndNormalizes() {
        when(eventMapper.selectRecentForDedup(any(), any(), anyInt())).thenReturn(List.of());
        when(eventMapper.insertIgnoreBatch(anyList())).thenAnswer(invocation -> ((List<?>) invocation.getArgument(0)).size());

        String longId = "https://example.com/" + "x".repeat(400);
        CollectedEvent event = CollectedEvent.builder()
                .externalId(longId).title("clamped event").url("https://example.com/long")
                .severity(150).confidence(new BigDecimal("1.500"))
                .eventType(null).build();

        service.ingest(source(), List.of(event));

        RiskIntelEvent saved = captured(1).get(0);
        assertEquals(100, saved.getSeverity());
        assertEquals(new BigDecimal("1.000"), saved.getConfidence());
        assertEquals("OTHER", saved.getEventType());
        assertEquals(71, saved.getExternalId().length(), "超长 external_id 应转为 sha256:<64hex>");
        assertTrue(saved.getExternalId().startsWith("sha256:"));
    }

    @Test
    @DisplayName("空批次：不查库、不写库")
    void ingest_empty_noop() {
        assertEquals(IngestSummary.empty(), service.ingest(source(), List.of()));
        verify(eventMapper, never()).insertIgnoreBatch(anyList());
    }

    // ==================== 夹具 ====================

    private static RiskIntelSource source() {
        return RiskIntelSource.builder().id(1L).sourceCode("gdelt").build();
    }

    private static CollectedEvent event(String url, String title) {
        return CollectedEvent.builder()
                .externalId(url)
                .title(title)
                .url(url)
                .publishedAt(LocalDateTime.of(2026, 12, 16, 5, 30))
                .eventType(RiskEventType.EXPORT_CONTROL)
                .severity(75)
                .confidence(new BigDecimal("0.700"))
                .countries(List.of("CN"))
                .actors(List.of("MOFCOM"))
                .hsCodes(List.of())
                .routes(List.of())
                .ports(List.of())
                .build();
    }

    @SuppressWarnings("unchecked")
    private List<RiskIntelEvent> captured(int expectedCalls) {
        ArgumentCaptor<List<RiskIntelEvent>> captor = ArgumentCaptor.forClass(List.class);
        verify(eventMapper, times(expectedCalls)).insertIgnoreBatch(captor.capture());
        return captor.getAllValues().stream().flatMap(List::stream).toList();
    }
}
