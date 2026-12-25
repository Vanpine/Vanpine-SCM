package cn.greensmartplanet.gsc.risk.digest;

import cn.greensmartplanet.gsc.risk.config.RiskIntelProperties;
import cn.greensmartplanet.gsc.risk.digest.impl.RiskIntelDigestServiceImpl;
import cn.greensmartplanet.gsc.risk.entity.RiskIntelDigest;
import cn.greensmartplanet.gsc.risk.entity.RiskIntelEvent;
import cn.greensmartplanet.gsc.risk.enums.RiskEventType;
import cn.greensmartplanet.gsc.risk.mapper.RiskIntelDigestMapper;
import cn.greensmartplanet.gsc.risk.mapper.RiskIntelEventMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 日报生成：统计口径、JSON 结构、摘要文案与幂等落库
 */
@ExtendWith(MockitoExtension.class)
class RiskIntelDigestServiceImplTest {

    private static final LocalDate DIGEST_DATE = LocalDate.of(2026, 12, 15);

    @Mock
    private RiskIntelEventMapper eventMapper;
    @Mock
    private RiskIntelDigestMapper digestMapper;

    private final RiskIntelProperties properties = new RiskIntelProperties();
    private final ObjectMapper objectMapper = new ObjectMapper();
    private RiskIntelDigestServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new RiskIntelDigestServiceImpl(eventMapper, digestMapper, properties, objectMapper);
    }

    @Test
    @DisplayName("分级统计：HIGH/MEDIUM/LOW 按规格 §10.3 阈值归类")
    void generateDaily_countsBySeverity() {
        when(eventMapper.selectForDigest(any(), any(), anyInt())).thenReturn(List.of(
                event(1L, RiskEventType.SANCTION, 80, "[\"CN\"]", "https://example.com/sanction"),
                event(1L, RiskEventType.POLICY, 50, "[\"US\",\"CN\"]", "https://example.com/policy"),
                event(2L, RiskEventType.WEATHER, 49, "[\"JP\"]", "https://example.com/weather")));
        when(digestMapper.upsert(any())).thenReturn(1);

        RiskIntelDigest digest = service.generateDaily(DIGEST_DATE);

        assertEquals(3, digest.getTotalEvents());
        assertEquals(1, digest.getHighCount(), "80 分应计入 HIGH");
        assertEquals(1, digest.getMediumCount(), "50 分应计入 MEDIUM");
        assertEquals(1, digest.getLowCount(), "49 分应计入 LOW");
        assertEquals(2, digest.getSourceCount(), "两个不同数据源");
        assertEquals(0L, digest.getTenantId());
        assertEquals(DIGEST_DATE, digest.getDigestDate());
        assertNotNull(digest.getId());
        assertNotNull(digest.getGeneratedAt());
    }

    @Test
    @DisplayName("统计窗口：按自然日 [00:00, 次日 00:00)")
    void generateDaily_windowIsNaturalDay() {
        when(eventMapper.selectForDigest(any(), any(), anyInt())).thenReturn(List.of());
        when(digestMapper.upsert(any())).thenReturn(1);

        service.generateDaily(DIGEST_DATE);

        verify(eventMapper).selectForDigest(
                eq(LocalDateTime.of(2026, 12, 15, 0, 0)),
                eq(LocalDateTime.of(2026, 12, 16, 0, 0)),
                eq(properties.getDigest().getWindowLimit()));
    }

    @Test
    @DisplayName("JSON 字段：类型/国家计数稳定排序，重点事件含原文链接")
    void generateDaily_jsonFields() {
        when(eventMapper.selectForDigest(any(), any(), anyInt())).thenReturn(List.of(
                event(1L, RiskEventType.SANCTION, 80, "[\"CN\"]", "https://example.com/sanction"),
                event(1L, RiskEventType.POLICY, 50, "[\"US\",\"CN\"]", "https://example.com/policy"),
                event(2L, RiskEventType.WEATHER, 49, "[\"JP\"]", "https://example.com/weather")));
        when(digestMapper.upsert(any())).thenReturn(1);

        RiskIntelDigest digest = service.generateDaily(DIGEST_DATE);

        assertTrue(digest.getTypeCounts().contains("\"SANCTION\":1"));
        assertTrue(digest.getCountryCounts().contains("\"CN\":2"), "CN 出现两次：" + digest.getCountryCounts());
        assertTrue(digest.getTopEvents().startsWith("["), "top_events 应是 JSON 数组");
        assertTrue(digest.getTopEvents().contains("https://example.com/sanction"),
                "重点事件必须带原文链接：" + digest.getTopEvents());
        assertTrue(digest.getTopEvents().contains("\"eventType\":\"SANCTION\""));
    }

    @Test
    @DisplayName("摘要文案：日期 + 分级数量 + 数据源数 + 重点事件标题")
    void generateDaily_summaryText() {
        when(eventMapper.selectForDigest(any(), any(), anyInt())).thenReturn(List.of(
                event(1L, RiskEventType.SANCTION, 80, "[\"CN\"]", "https://example.com/sanction"),
                event(1L, RiskEventType.POLICY, 50, "[\"US\",\"CN\"]", "https://example.com/policy")));
        when(digestMapper.upsert(any())).thenReturn(1);

        RiskIntelDigest digest = service.generateDaily(DIGEST_DATE);

        assertTrue(digest.getSummary().contains("2026-12-15"));
        assertTrue(digest.getSummary().contains("HIGH 1"));
        assertTrue(digest.getSummary().contains("MEDIUM 1"));
        assertTrue(digest.getSummary().contains("覆盖 1 个数据源"));
        assertTrue(digest.getSummary().contains("主要类型"));
        assertTrue(digest.getSummary().contains("重点事件"));
    }

    @Test
    @DisplayName("空日：仍生成一行零值日报（页面/助手不会因为缺行报错）")
    void generateDaily_emptyDay_stillUpserts() {
        when(eventMapper.selectForDigest(any(), any(), anyInt())).thenReturn(List.of());
        when(digestMapper.upsert(any())).thenReturn(1);

        RiskIntelDigest digest = service.generateDaily(DIGEST_DATE);

        assertEquals(0, digest.getTotalEvents());
        assertEquals(0, digest.getHighCount());
        assertEquals(0, digest.getSourceCount());
        assertTrue(digest.getSummary().contains("0 条地缘风险事件"));
    }

    @Test
    @DisplayName("幂等落库：调 upsert（唯一键 + ON DUPLICATE KEY UPDATE），不是 insert")
    void generateDaily_upsertForIdempotency() {
        when(eventMapper.selectForDigest(any(), any(), anyInt())).thenReturn(List.of());
        when(digestMapper.upsert(any())).thenReturn(1);

        service.generateDaily(DIGEST_DATE);

        ArgumentCaptor<RiskIntelDigest> captor = ArgumentCaptor.forClass(RiskIntelDigest.class);
        verify(digestMapper).upsert(captor.capture());
        assertEquals(DIGEST_DATE, captor.getValue().getDigestDate());
        assertEquals(0L, captor.getValue().getTenantId());
    }

    private static final java.util.concurrent.atomic.AtomicLong ID_SEQ =
            new java.util.concurrent.atomic.AtomicLong(1000L);

    private static RiskIntelEvent event(Long sourceId, RiskEventType type, int severity,
                                        String countries, String url) {
        return RiskIntelEvent.builder()
                .id(ID_SEQ.incrementAndGet())
                .sourceId(sourceId)
                .title(type + " event for digest")
                .eventType(type.name())
                .severity(severity)
                .confidence(new BigDecimal("0.900"))
                .countries(countries)
                .url(url)
                .publishedAt(LocalDateTime.of(2026, 12, 15, 10, 0))
                .build();
    }
}
