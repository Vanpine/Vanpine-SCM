package cn.greensmartplanet.gsc.risk.collector;

import cn.greensmartplanet.gsc.risk.enums.RiskEventType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

import cn.greensmartplanet.gsc.risk.support.Times;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * GDACS RSS 解析（本地固定样本）
 */
class GdacsRssCollectorTest {

    @Test
    @DisplayName("样本解析：2 条有效，1 条演练事件丢弃")
    void parse_sample_skipsTemporary() throws Exception {
        ParseResult result = GdacsRssCollector.parse(sample("gdacs-rss.xml"));

        assertEquals(2, result.events().size());
        assertEquals(1, result.skipped(), "gdacs:temporary=true 的演练记录必须丢弃");
    }

    @Test
    @DisplayName("字段映射：external_id=guid、链接、国家、发布时间、告警等级→严重度")
    void parse_mapsFields() throws Exception {
        CollectedEvent event = GdacsRssCollector.parse(sample("gdacs-rss.xml")).events().get(0);

        assertEquals("gdacs:TC1000555", event.getExternalId());
        assertEquals("Tropical cyclone RED alert in Bay of Bengal", event.getTitle());
        assertEquals("http://www.gdacs.org/report.aspx?eventtype=TC&eventid=1000555", event.getUrl(),
                "XML 实体 &amp; 应被解析为 &");
        assertEquals(RiskEventType.WEATHER, event.getEventType());
        assertEquals(90, event.getSeverity(), "Red 告警基线严重度 90");
        assertEquals(java.util.List.of("India; Bangladesh"), event.getCountries());
        assertEquals(java.util.List.of("GDACS:TC", "alert:Red"), event.getActors());
        assertEquals(Times.fromInstant(Instant.parse("2026-12-16T01:12:49Z")), event.getPublishedAt());
        assertTrue(event.getSummary().contains("Wind speed 150 km/h"),
                "量级信息应拼进摘要：" + event.getSummary());
    }

    @Test
    @DisplayName("Green 告警：严重度基线 40")
    void parse_greenAlert_lowSeverity() throws Exception {
        CollectedEvent event = GdacsRssCollector.parse(sample("gdacs-rss.xml")).events().get(1);

        assertEquals("gdacs:EQ1582816", event.getExternalId());
        assertEquals(40, event.getSeverity());
        assertEquals(java.util.List.of("Japan"), event.getCountries());
    }

    @Test
    @DisplayName("非法 XML：抛 CollectorParseException")
    void parse_malformedXml_throws() {
        assertThrows(CollectorParseException.class,
                () -> GdacsRssCollector.parse("<rss><channel><item>broken"));
    }

    @Test
    @DisplayName("空 XML：返回空结果")
    void parse_blank_empty() throws Exception {
        assertTrue(GdacsRssCollector.parse("").events().isEmpty());
    }

    private String sample(String name) throws IOException {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("samples/" + name)) {
            assertNotNull(in, "样本文件缺失：" + name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
