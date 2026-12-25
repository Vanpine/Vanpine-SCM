package cn.greensmartplanet.gsc.risk.collector;

import cn.greensmartplanet.gsc.risk.enums.RiskEventType;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * US Federal Register API 解析（本地固定样本）
 */
class FederalRegisterCollectorTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    @DisplayName("样本解析：2 条有效，缺 html_url 的 1 条丢弃")
    void parse_sample_dropsMissingUrl() throws Exception {
        var outcome = FederalRegisterCollector.parse(sample("federal-register.json"), objectMapper);

        assertEquals(2, outcome.result().events().size());
        assertEquals(1, outcome.result().skipped());
    }

    @Test
    @DisplayName("字段映射：external_id=document_number、摘要、发布日、机构、国家=US")
    void parse_mapsFields() throws Exception {
        CollectedEvent event = FederalRegisterCollector.parse(sample("federal-register.json"), objectMapper)
                .result().events().get(0);

        assertEquals("fr:2026-25624", event.getExternalId());
        assertEquals("Additions to the Entity List: advanced computing items", event.getTitle());
        assertEquals("https://www.federalregister.gov/documents/2026/12/16/2026-25624/additions-to-the-entity-list",
                event.getUrl());
        assertEquals(RiskEventType.EXPORT_CONTROL, event.getEventType());
        assertEquals(LocalDateTime.of(2026, 12, 16, 0, 0), event.getPublishedAt());
        assertEquals(java.util.List.of("US"), event.getCountries());
        assertEquals(java.util.List.of("Commerce Department", "FR:Rule"), event.getActors());
        assertTrue(event.getSummary().contains("Entity List"));
    }

    @Test
    @DisplayName("反倾销标题：归类 TARIFF")
    void parse_antidumping_tariff() throws Exception {
        CollectedEvent event = FederalRegisterCollector.parse(sample("federal-register.json"), objectMapper)
                .result().events().get(1);

        assertEquals(RiskEventType.TARIFF, event.getEventType());
    }

    @Test
    @DisplayName("游标=本批最大发布日期（下一轮增量起点）")
    void parse_cursorIsMaxPublicationDate() throws Exception {
        var outcome = FederalRegisterCollector.parse(sample("federal-register.json"), objectMapper);

        assertEquals(LocalDate.of(2026, 12, 16), outcome.maxPublicationDate());
    }

    @Test
    @DisplayName("游标计算：合法游标直接用；非法游标退回按回溯小时数")
    void resolveSince_cursorHandling() {
        assertEquals(LocalDate.of(2026, 12, 15),
                FederalRegisterCollector.resolveSince("2026-12-15", 48));

        LocalDate fallback = FederalRegisterCollector.resolveSince("not-a-date", 48);
        assertTrue(fallback.isAfter(LocalDate.now().minusDays(5)), "非法游标应退回近 48 小时");
    }

    @Test
    @DisplayName("非法 JSON：抛 CollectorParseException")
    void parse_malformedJson_throws() {
        assertThrows(CollectorParseException.class,
                () -> FederalRegisterCollector.parse("<html>maintenance</html>", objectMapper));
    }

    @Test
    @DisplayName("no results 字段：空结果")
    void parse_missingResults_empty() throws Exception {
        var outcome = FederalRegisterCollector.parse("{\"count\":0}", objectMapper);

        assertEquals(0, outcome.result().events().size());
        assertEquals(null, outcome.maxPublicationDate());
    }

    private String sample(String name) throws IOException {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("samples/" + name)) {
            assertNotNull(in, "样本文件缺失：" + name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
