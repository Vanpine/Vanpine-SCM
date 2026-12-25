package cn.greensmartplanet.gsc.risk.collector;

import cn.greensmartplanet.gsc.risk.enums.RiskEventType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * UN 安理会 consolidated XML 解析（本地固定样本）
 */
class UnSanctionsCollectorTest {

    @Test
    @DisplayName("样本解析：个人 + 实体各 1 条，缺 DATAID 的 1 条丢弃")
    void parse_sample_dropsMissingDataId() throws Exception {
        ParseResult result = UnSanctionsCollector.parse(sample("un-consolidated.xml"));

        assertEquals(2, result.events().size());
        assertEquals(1, result.skipped());
    }

    @Test
    @DisplayName("个人：姓名拼接、国籍列表、名单类型、列名日期")
    void parse_individual_mapsFields() throws Exception {
        CollectedEvent event = UnSanctionsCollector.parse(sample("un-consolidated.xml")).events().get(0);

        assertEquals("un:6907993", event.getExternalId());
        assertEquals("ERIC BADEGE", event.getTitle());
        assertEquals("https://www.un.org/securitycouncil/content/un-sc-consolidated-list", event.getUrl());
        assertEquals(RiskEventType.SANCTION, event.getEventType());
        assertEquals(85, event.getSeverity());
        assertEquals(java.util.List.of("Democratic Republic of the Congo"), event.getCountries());
        assertEquals(java.util.List.of("UN-LIST:DRC"), event.getActors());
        assertEquals(LocalDateTime.of(2012, 12, 31, 0, 0), event.getPublishedAt());
        assertTrue(event.getSummary().contains("CDi.001"));
    }

    @Test
    @DisplayName("实体：无国籍时国家为空，标题取 FIRST_NAME")
    void parse_entity_mapsFields() throws Exception {
        CollectedEvent event = UnSanctionsCollector.parse(sample("un-consolidated.xml")).events().get(1);

        assertEquals("un:6908402", event.getExternalId());
        assertEquals("ADF", event.getTitle());
        assertEquals(java.util.List.of(), event.getCountries());
        assertEquals(LocalDateTime.of(2014, 6, 30, 0, 0), event.getPublishedAt());
    }

    @Test
    @DisplayName("非法 XML：抛 CollectorParseException")
    void parse_malformedXml_throws() {
        assertThrows(CollectorParseException.class,
                () -> UnSanctionsCollector.parse("<CONSOLIDATED_LIST><INDIVIDUALS>"));
    }

    private String sample(String name) throws IOException {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("samples/" + name)) {
            assertNotNull(in, "样本文件缺失：" + name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
