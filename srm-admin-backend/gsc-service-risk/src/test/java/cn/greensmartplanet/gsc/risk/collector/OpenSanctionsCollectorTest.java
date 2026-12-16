package cn.greensmartplanet.gsc.risk.collector;

import cn.greensmartplanet.gsc.risk.enums.RiskEventType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * OpenSanctions targets.simple.csv 解析（本地固定样本）
 */
class OpenSanctionsCollectorTest {

    private static final LocalDateTime CHANGED_SINCE = LocalDateTime.of(2026, 12, 1, 0, 0);

    @Test
    @DisplayName("只保留窗口内有变更的实体：1 条有效，2 条跳过")
    void parse_onlyRecentChanges() throws Exception {
        ParseResult result = parseSample(CHANGED_SINCE);

        assertEquals(1, result.events().size());
        assertEquals(2, result.skipped(), "旧记录与无变更时间的记录应被跳过");
    }

    @Test
    @DisplayName("字段映射：external_id=实体 id、实体页链接、类型/项目进入行为体")
    void parse_mapsFields() throws Exception {
        CollectedEvent event = parseSample(CHANGED_SINCE).events().get(0);

        assertEquals("opensanctions:NK-223BSVnvKHYB96adihNXXZ", event.getExternalId());
        assertEquals("Abrau", event.getTitle());
        assertEquals("https://www.opensanctions.org/entities/NK-223BSVnvKHYB96adihNXXZ/", event.getUrl());
        assertEquals(RiskEventType.SANCTION, event.getEventType());
        assertEquals(85, event.getSeverity());
        assertEquals(java.util.List.of("Vessel", "EU-MARE", "EU-RUS"), event.getActors());
        assertEquals(java.util.List.of(), event.getCountries());
        assertEquals(LocalDateTime.of(2026, 12, 15, 9, 16, 8), event.getPublishedAt());
        assertTrue(event.getSummary().contains("EU Sanctions Map"));
    }

    @Test
    @DisplayName("窗口放宽后：无 last_change 的记录退回 first_seen 参与判断")
    void parse_wideWindow_includesFirstSeenOnly() throws Exception {
        ParseResult result = parseSample(LocalDateTime.of(2019, 1, 1, 0, 0));

        assertEquals(3, result.events().size());
        CollectedEvent old = result.events().get(2);
        assertEquals("opensanctions:NK-223OLDp8MRkdJMDiqXn9", old.getExternalId());
        assertEquals(LocalDateTime.of(2020, 1, 1, 0, 0), old.getPublishedAt());
    }

    @Test
    @DisplayName("多值字段（分号分隔）：拆成列表")
    void splitValues_semicolon() {
        assertEquals(java.util.List.of("EU-MARE", "EU-RUS"),
                OpenSanctionsCollector.splitValues("EU-MARE;EU-RUS"));
        assertEquals(java.util.List.of("mm"), OpenSanctionsCollector.splitValues(" mm "));
        assertEquals(java.util.List.of(), OpenSanctionsCollector.splitValues("  "));
    }

    @Test
    @DisplayName("索引资源定位：命中 targets.simple.csv 的下载地址")
    void findResourceUrl_picksTarget() throws Exception {
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var index = mapper.readTree("{\"resources\":[{\"name\":\"names.txt\",\"url\":\"https://a/names.txt\"},"
                + "{\"name\":\"targets.simple.csv\",\"url\":\"https://a/targets.simple.csv\"}]}");

        assertEquals("https://a/targets.simple.csv",
                OpenSanctionsCollector.findResourceUrl(index, "targets.simple.csv"));
        assertEquals(null, OpenSanctionsCollector.findResourceUrl(index, "missing.csv"));
    }

    private ParseResult parseSample(LocalDateTime changedSince) throws Exception {
        try (InputStream in = new ByteArrayInputStream(
                sample("opensanctions.csv").getBytes(StandardCharsets.UTF_8))) {
            return OpenSanctionsCollector.parse(in, changedSince);
        }
    }

    private String sample(String name) throws IOException {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("samples/" + name)) {
            assertNotNull(in, "样本文件缺失：" + name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
