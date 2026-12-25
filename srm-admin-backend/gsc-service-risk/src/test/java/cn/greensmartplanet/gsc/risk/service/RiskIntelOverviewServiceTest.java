package cn.greensmartplanet.gsc.risk.service;

import cn.greensmartplanet.gsc.api.risk.dto.RiskIntelCountryRiskDTO;
import cn.greensmartplanet.gsc.api.risk.dto.RiskIntelEventBriefDTO;
import cn.greensmartplanet.gsc.api.risk.dto.RiskIntelOverviewDTO;
import cn.greensmartplanet.gsc.api.risk.dto.RiskIntelTypeCountDTO;
import cn.greensmartplanet.gsc.risk.mapper.RiskIntelEventMapper;
import cn.greensmartplanet.gsc.risk.projection.CountryRiskRow;
import cn.greensmartplanet.gsc.risk.projection.LatestEventRow;
import cn.greensmartplanet.gsc.risk.projection.TypeCountRow;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 工作台概览：国家归一合并、统计口径、窗口与条数收敛、空数据兜底。
 */
@ExtendWith(MockitoExtension.class)
class RiskIntelOverviewServiceTest {

    /** 高危阈值，与 RiskIntelOverviewService 内部常量保持一致 */
    private static final int HIGH_THRESHOLD = 75;

    @Mock
    private RiskIntelEventMapper eventMapper;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private RiskIntelOverviewService service;

    @BeforeEach
    void setUp() {
        service = new RiskIntelOverviewService(eventMapper, objectMapper);
    }

    @Test
    @DisplayName("同一国家的多个原始标签合并成一个 ISO2：计数累加、严重度取最大")
    void overview_mergesRawLabelsIntoOneCountry() {
        when(eventMapper.countHighSeveritySince(any(), anyInt())).thenReturn(5);
        when(eventMapper.countSince(any())).thenReturn(9);
        when(eventMapper.countDistinctSourceSince(any())).thenReturn(3);
        // 同一个中国被三个源写成三种形式，必须合并
        when(eventMapper.selectCountryRisk(any(), eq(HIGH_THRESHOLD))).thenReturn(List.of(
                countryRow("China", 3, 80, 1),
                countryRow("CN", 2, 60, 0),
                countryRow("中国", 1, 90, 1)));
        when(eventMapper.countByTypeSince(any())).thenReturn(List.of(typeRow("POLICY", 4)));
        when(eventMapper.selectLatestBrief(anyInt())).thenReturn(List.of());

        RiskIntelOverviewDTO result = service.overview(24, 8);

        assertEquals(1, result.getCountries().size(), "三种标签应合并成一个国家");
        RiskIntelCountryRiskDTO china = result.getCountries().get(0);
        assertEquals("CN", china.getCountryCode());
        assertEquals("中国", china.getNameZh());
        assertEquals(6, china.getEventCount(), "3 + 2 + 1");
        assertEquals(2, china.getHighCount(), "1 + 0 + 1");
        assertEquals(90, china.getMaxSeverity(), "取最大而不是求和");
        assertEquals(1, result.getCountryCount());
    }

    @Test
    @DisplayName("无法识别的国家标签被丢弃，不影响其它国家")
    void overview_dropsUnknownCountryLabel() {
        when(eventMapper.selectCountryRisk(any(), anyInt())).thenReturn(List.of(
                countryRow("China", 2, 70, 0),
                countryRow("Atlantis", 9, 100, 9)));
        when(eventMapper.countByTypeSince(any())).thenReturn(List.of());
        when(eventMapper.selectLatestBrief(anyInt())).thenReturn(List.of());

        RiskIntelOverviewDTO result = service.overview(24, 8);

        assertEquals(1, result.getCountries().size());
        assertEquals("CN", result.getCountries().get(0).getCountryCode());
    }

    @Test
    @DisplayName("地图按最高严重度倒序，同分时事件多的在前")
    void overview_sortsCountriesBySeverityThenCount() {
        when(eventMapper.selectCountryRisk(any(), anyInt())).thenReturn(List.of(
                countryRow("Japan", 2, 60, 0),
                countryRow("China", 1, 90, 1),
                countryRow("United States", 8, 60, 0)));
        when(eventMapper.countByTypeSince(any())).thenReturn(List.of());
        when(eventMapper.selectLatestBrief(anyInt())).thenReturn(List.of());

        List<RiskIntelCountryRiskDTO> countries = service.overview(24, 8).getCountries();

        assertEquals(List.of("CN", "US", "JP"),
                countries.stream().map(RiskIntelCountryRiskDTO::getCountryCode).toList());
    }

    @Test
    @DisplayName("空数据：全 0 + 空列表，不抛异常")
    void overview_emptyData() {
        when(eventMapper.selectCountryRisk(any(), anyInt())).thenReturn(List.of());
        when(eventMapper.countByTypeSince(any())).thenReturn(List.of());
        when(eventMapper.selectLatestBrief(anyInt())).thenReturn(List.of());

        RiskIntelOverviewDTO result = service.overview(24, 8);

        assertEquals(0, result.getHighSeverity24h());
        assertEquals(0, result.getTodayNew());
        assertEquals(0, result.getCountryCount());
        assertEquals(0, result.getSourceCount());
        assertTrue(result.getCountries().isEmpty());
        assertTrue(result.getTypes().isEmpty());
        assertTrue(result.getLatest().isEmpty());
    }

    @Test
    @DisplayName("窗口只认 24/168/720，非法值收敛到 24 小时")
    void overview_normalizesWindow() {
        when(eventMapper.selectCountryRisk(any(), anyInt())).thenReturn(List.of());
        when(eventMapper.countByTypeSince(any())).thenReturn(List.of());
        when(eventMapper.selectLatestBrief(anyInt())).thenReturn(List.of());

        ArgumentCaptor<LocalDateTime> sinceCaptor = ArgumentCaptor.forClass(LocalDateTime.class);
        service.overview(999, 8);
        verify(eventMapper).countDistinctSourceSince(sinceCaptor.capture());

        long hours = Duration.between(sinceCaptor.getValue(), LocalDateTime.now()).toHours();
        assertEquals(24, hours, "非法窗口应按 24 小时处理");
    }

    @Test
    @DisplayName("合法窗口 720 按 30 天处理，条数上限收敛到 50")
    void overview_acceptsAllowedWindowAndClampsTop() {
        when(eventMapper.selectCountryRisk(any(), anyInt())).thenReturn(List.of());
        when(eventMapper.countByTypeSince(any())).thenReturn(List.of());
        when(eventMapper.selectLatestBrief(anyInt())).thenReturn(List.of());

        ArgumentCaptor<LocalDateTime> sinceCaptor = ArgumentCaptor.forClass(LocalDateTime.class);
        service.overview(720, 999);
        verify(eventMapper).countDistinctSourceSince(sinceCaptor.capture());
        verify(eventMapper).selectLatestBrief(50);

        long hours = Duration.between(sinceCaptor.getValue(), LocalDateTime.now()).toHours();
        assertEquals(720, hours);
    }

    @Test
    @DisplayName("最新事件：国家标签转中文名，ID 转字符串，条数 0 走默认 8")
    void overview_mapsLatestEventBrief() {
        LatestEventRow row = new LatestEventRow();
        row.setId(1234567890123456789L);
        row.setTitle("商务部新增稀土出口许可要求");
        row.setEventType("EXPORT_CONTROL");
        row.setSeverity(88);
        row.setUrl("https://example.com/news/1");
        row.setCountries("[\"China\",\"Japan\"]");

        when(eventMapper.selectCountryRisk(any(), anyInt())).thenReturn(List.of());
        when(eventMapper.countByTypeSince(any())).thenReturn(List.of());
        when(eventMapper.selectLatestBrief(anyInt())).thenReturn(List.of(row));

        RiskIntelOverviewDTO result = service.overview(24, 0);

        verify(eventMapper).selectLatestBrief(8);
        RiskIntelEventBriefDTO brief = result.getLatest().get(0);
        assertEquals("1234567890123456789", brief.getId());
        assertEquals(88, brief.getSeverity());
        assertEquals("中国", brief.getCountryNameZh(), "取首个可识别国家");
        assertEquals("https://example.com/news/1", brief.getUrl());
    }

    @Test
    @DisplayName("最新事件没有任何可识别国家时，国家名为 null")
    void overview_latestWithoutKnownCountry() {
        LatestEventRow row = new LatestEventRow();
        row.setId(1L);
        row.setTitle("OFAC 新增 SDN");
        row.setEventType("SANCTION");
        row.setSeverity(85);
        row.setUrl("https://example.com/news/2");
        row.setCountries(null);

        when(eventMapper.selectCountryRisk(any(), anyInt())).thenReturn(List.of());
        when(eventMapper.countByTypeSince(any())).thenReturn(List.of());
        when(eventMapper.selectLatestBrief(anyInt())).thenReturn(List.of(row));

        assertNull(service.overview(24, 8).getLatest().get(0).getCountryNameZh());
    }

    @Test
    @DisplayName("类型分布按 SQL 返回顺序透传，计数为 null 时兜底 0")
    void overview_passesThroughTypeCounts() {
        TypeCountRow row = new TypeCountRow();
        row.setEventType("OTHER");
        row.setEventCount(null);

        when(eventMapper.selectCountryRisk(any(), anyInt())).thenReturn(List.of());
        when(eventMapper.countByTypeSince(any())).thenReturn(List.of(row));
        when(eventMapper.selectLatestBrief(anyInt())).thenReturn(List.of());

        RiskIntelTypeCountDTO type = service.overview(24, 8).getTypes().get(0);

        assertEquals("OTHER", type.getEventType());
        assertEquals(0, type.getCount());
    }

    private static CountryRiskRow countryRow(String raw, int eventCount, int maxSeverity, int highCount) {
        CountryRiskRow row = new CountryRiskRow();
        row.setRawCountry(raw);
        row.setEventCount(eventCount);
        row.setMaxSeverity(maxSeverity);
        row.setHighCount(highCount);
        return row;
    }

    private static TypeCountRow typeRow(String eventType, int count) {
        TypeCountRow row = new TypeCountRow();
        row.setEventType(eventType);
        row.setEventCount(count);
        return row;
    }
}
