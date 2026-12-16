package cn.greensmartplanet.gsc.risk.collector;

import cn.greensmartplanet.gsc.risk.enums.RiskEventType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * OFAC SDN CSV 解析（本地固定样本）
 */
class OfacSdnCollectorTest {

    private ParseResult parseSample() throws Exception {
        return OfacSdnCollector.parse(sample("ofac-sdn.csv"));
    }

    @Test
    @DisplayName("样本解析：3 条有效，缺 ent_num 的 1 条丢弃")
    void parse_sample_dropsMissingEntNum() throws Exception {
        ParseResult result = parseSample();

        assertEquals(3, result.events().size());
        assertEquals(1, result.skipped());
    }

    @Test
    @DisplayName("字段映射：external_id=ent_num、名称、官方检索页链接、制裁项目")
    void parse_mapsFields() throws Exception {
        CollectedEvent event = parseSample().events().get(0);

        assertEquals("ofac-sdn:2676", event.getExternalId());
        assertEquals("AEROCARIBBEAN AIRLINES", event.getTitle());
        assertEquals("https://sanctionssearch.ofac.treas.gov/Details.aspx?id=2676", event.getUrl());
        assertEquals(RiskEventType.SANCTION, event.getEventType());
        assertEquals(85, event.getSeverity());
        assertEquals(java.util.List.of("CUBA"), event.getActors(), "-0- 占位符应被归一为空");
        assertNull(event.getPublishedAt(), "名单快照没有发布时间，入库时回填采集时间");
        assertTrue(event.getEvidenceQuote().contains("BNC"));
    }

    @Test
    @DisplayName("备注里的逗号与分号：被完整保留（RFC4180 解析）")
    void parse_remarksWithComma_kept() throws Exception {
        CollectedEvent event = parseSample().events().get(1);

        assertEquals("ofac-sdn:12345", event.getExternalId());
        assertTrue(event.getSummary().contains("Commodities, technology and parts; exporter of dual-use goods"),
                "备注应完整保留：" + event.getSummary());
        assertTrue(event.getActors().contains("SDGT"));
    }

    @Test
    @DisplayName("船舶类实体：类型与旗国进入行为体")
    void parse_vessel_keepsTypeAndProgram() throws Exception {
        CollectedEvent event = parseSample().events().get(2);

        assertEquals("ofac-sdn:99999", event.getExternalId());
        assertEquals("VESSEL ONE", event.getTitle());
        assertEquals(java.util.List.of("IRAN", "Vessel"), event.getActors());
    }

    @Test
    @DisplayName("空 CSV：空结果")
    void parse_blank_empty() throws Exception {
        assertTrue(OfacSdnCollector.parse("").events().isEmpty());
        assertTrue(OfacSdnCollector.parse(null).events().isEmpty());
    }

    private String sample(String name) throws IOException {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("samples/" + name)) {
            assertNotNull(in, "样本文件缺失：" + name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
