package cn.greensmartplanet.gsc.risk.collector;

import cn.greensmartplanet.gsc.risk.enums.RiskEventType;
import cn.greensmartplanet.gsc.risk.support.Times;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * GDELT DOC API 解析（本地固定样本，不打真实外网）
 */
class GdeltDocCollectorTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    @DisplayName("样本解析：2 条有效、2 条因缺链接/缺标题丢弃")
    void parse_sample_keepsValidDropsInvalid() throws Exception {
        ParseResult result = GdeltDocCollector.parse(sample("gdelt-doc.json"), objectMapper);

        assertEquals(2, result.events().size());
        assertEquals(2, result.skipped(), "缺 URL 与缺标题的各 1 条");
    }

    @Test
    @DisplayName("字段映射：external_id=URL、标题、原文链接、发布时间、国家、行为体")
    void parse_mapsFields() throws Exception {
        CollectedEvent event = GdeltDocCollector.parse(sample("gdelt-doc.json"), objectMapper)
                .events().get(0);

        assertEquals("https://example.com/news/export-controls-chips", event.getExternalId());
        assertEquals("US announces new export control rules on advanced chips", event.getTitle());
        assertEquals("https://example.com/news/export-controls-chips", event.getUrl());
        assertEquals(RiskEventType.EXPORT_CONTROL, event.getEventType(),
                "标题含 export control，应归类为 EXPORT_CONTROL");
        // 严重度 = 类型基线(EXPORT_CONTROL 75) + 中信号("control" +6)
        assertEquals(81, event.getSeverity());
        assertEquals(java.util.List.of("United States"), event.getCountries());
        assertEquals(java.util.List.of("example.com", "lang:English"), event.getActors());
        // seendate 20261216T053000Z 是 UTC，换算到系统默认时区
        LocalDateTime publishedAt = event.getPublishedAt();
        assertNotNull(publishedAt);
        assertEquals(Times.fromInstant(Instant.parse("2026-12-16T05:30:00Z")), publishedAt);
    }

    @Test
    @DisplayName("第二条按关键词归为 TARIFF")
    void parse_secondArticle_tariff() throws Exception {
        CollectedEvent event = GdeltDocCollector.parse(sample("gdelt-doc.json"), objectMapper)
                .events().get(1);

        assertEquals(RiskEventType.TARIFF, event.getEventType());
        // 基线(TARIFF 65) + 强信号("take effect" +15) + 中信号("tariffs" +6)
        assertEquals(86, event.getSeverity());
    }

    @Test
    @DisplayName("非 JSON 响应（限流文本）：抛 CollectorParseException")
    void parse_rateLimitPlainText_throws() {
        String rateLimit = "Please limit requests to one every 5 seconds or contact kalev.leetaru5@gmail.com";

        assertThrows(CollectorParseException.class,
                () -> GdeltDocCollector.parse(rateLimit, objectMapper));
    }

    @Test
    @DisplayName("无 articles 字段：返回空结果而不是错误")
    void parse_noArticles_emptyResult() throws Exception {
        ParseResult result = GdeltDocCollector.parse("{\"message\":\"no matches\"}", objectMapper);

        assertEquals(0, result.events().size());
        assertEquals(0, result.skipped());
    }

    @Test
    @DisplayName("空响应体：返回空结果")
    void parse_blank_emptyResult() throws Exception {
        assertTrue(GdeltDocCollector.parse("", objectMapper).events().isEmpty());
        assertTrue(GdeltDocCollector.parse(null, objectMapper).events().isEmpty());
    }

    @Test
    @DisplayName("请求地址：含 mode/format/maxrecords/timespan，query 保留 GDELT 引号语法")
    void buildRequestUrl_keepsQuerySyntax() {
        var config = new cn.greensmartplanet.gsc.risk.config.RiskIntelProperties.Gdelt();
        config.setUrl("https://api.gdeltproject.org/api/v2/doc/doc");
        config.setQuery("sanctions OR \"export control\"");
        config.setMaxRecords(300); // 超过 API 上限 250，应被收敛
        config.setTimespan("1d");

        String url = GdeltDocCollector.buildRequestUrl(config);

        assertTrue(url.contains("mode=artlist"));
        assertTrue(url.contains("format=json"));
        assertTrue(url.contains("maxrecords=250"), "maxrecords 应被限制到 250");
        assertTrue(url.contains("sanctions%20OR%20%22export%20control%22"),
                "空格转 %20，引号保留：" + url);
        assertFalse(url.contains(" "), "地址不允许出现裸空格");
    }

    @Test
    @DisplayName("空 URL 的条目：不进入结果")
    void parse_emptyUrl_dropped() throws Exception {
        String json = "{\"articles\":[{\"url\":\"\",\"title\":\"x\",\"seendate\":\"20261216T053000Z\"}]}";

        ParseResult result = GdeltDocCollector.parse(json, objectMapper);

        assertEquals(0, result.events().size());
        assertEquals(1, result.skipped());
    }

    /** 读本地样本（classpath:samples/），测试不打网络 */
    private String sample(String name) throws IOException {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("samples/" + name)) {
            assertNotNull(in, "样本文件缺失：" + name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
