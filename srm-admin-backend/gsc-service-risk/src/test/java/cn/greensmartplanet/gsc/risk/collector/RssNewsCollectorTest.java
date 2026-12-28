package cn.greensmartplanet.gsc.risk.collector;

import cn.greensmartplanet.gsc.risk.config.RiskIntelProperties;
import cn.greensmartplanet.gsc.risk.enums.RiskEventType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * RSS 新闻采集器：结构解析、必填校验、国家扫描、兜底类型
 * <p>
 * 用真实 gCaptain / Supply Chain Dive 的条目形态构造样本，避免样本过于理想化
 * 掩盖真实 feed 的差异（CDATA、HTML 摘要、guid 缺失等）。
 */
class RssNewsCollectorTest {

    private static RiskIntelProperties.RssFeed feed(RiskEventType fallback) {
        RiskIntelProperties.RssFeed config = new RiskIntelProperties.RssFeed();
        config.setCode("gcaptain");
        config.setName("gCaptain 航运新闻");
        config.setUrl("https://gcaptain.com/feed/");
        config.setFallbackType(fallback);
        return config;
    }

    private static String rss(String items) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<rss version=\"2.0\"><channel><title>gCaptain</title>" + items
                + "</channel></rss>";
    }

    @Test
    @DisplayName("正常条目：标题/链接/guid/国家/发布时间全部解析出来")
    void parse_normalItem() throws Exception {
        String xml = rss("""
                <item>
                  <title><![CDATA[Two Tankers Attacked Off Oman, UKMTO Says]]></title>
                  <link>https://gcaptain.com/two-tankers-attacked-off-oman/</link>
                  <guid isPermaLink="false">https://gcaptain.com/?p=123456</guid>
                  <pubDate>Sat, 26 Dec 2026 08:30:00 +0000</pubDate>
                  <description><![CDATA[<p>Two tankers were attacked off the coast of <b>Oman</b>.</p>]]></description>
                </item>
                """);

        ParseResult result = RssNewsCollector.parse(xml, feed(RiskEventType.ROUTE_DISRUPTION));

        assertEquals(1, result.events().size());
        CollectedEvent event = result.events().get(0);
        assertEquals("Two Tankers Attacked Off Oman, UKMTO Says", event.getTitle());
        assertEquals("https://gcaptain.com/two-tankers-attacked-off-oman/", event.getUrl());
        assertTrue(event.getExternalId().startsWith("gcaptain:"), "externalId 必须带源前缀便于跨源去重");
        assertNotNull(event.getPublishedAt(), "pubDate 必须解析成时间");
        // 摘要里的 HTML 标签要剥掉，否则摘要字段会带 <p>/<b>
        assertTrue(event.getSummary() == null || !event.getSummary().contains("<p>"));
        // RSS 没有国家字段，国家由正文扫描得出 —— 这是事件能上地图的前提
        assertEquals(List.of("OM"), event.getCountries());
    }

    @Test
    @DisplayName("缺链接或缺标题的条目丢弃并计入 skipped，不抛异常")
    void parse_skipsInvalidItems() throws Exception {
        String xml = rss("""
                <item><title>No link here</title></item>
                <item><link>https://gcaptain.com/no-title/</link></item>
                <item><title>Valid</title><link>https://gcaptain.com/valid/</link><guid>v-1</guid></item>
                """);

        ParseResult result = RssNewsCollector.parse(xml, feed(RiskEventType.OTHER));

        assertEquals(1, result.events().size());
        assertEquals(2, result.skipped());
        assertEquals("Valid", result.events().get(0).getTitle());
    }

    @Test
    @DisplayName("关键词识别不出类型时用该源的兜底类型，严重度按类型取基线")
    void parse_usesFallbackType() throws Exception {
        String xml = rss("""
                <item>
                  <title>Weekly fuel price bulletin</title>
                  <link>https://gcaptain.com/fuel-price/</link>
                  <guid>fuel-1</guid>
                </item>
                """);

        CollectedEvent event = RssNewsCollector.parse(xml, feed(RiskEventType.ROUTE_DISRUPTION))
                .events().get(0);

        assertEquals(RiskEventType.ROUTE_DISRUPTION, event.getEventType(),
                "没有关键词命中时必须回落到配置的兜底类型");
        assertTrue(event.getSeverity() > 0, "严重度必须取类型基线，不能为 0");
    }

    @Test
    @DisplayName("空响应返回空结果；非法 XML 抛 CollectorParseException")
    void parse_emptyAndMalformed() throws Exception {
        assertTrue(RssNewsCollector.parse("", feed(RiskEventType.OTHER)).events().isEmpty());
        assertTrue(RssNewsCollector.parse("   ", feed(RiskEventType.OTHER)).events().isEmpty());
        assertThrows(CollectorParseException.class,
                () -> RssNewsCollector.parse("not xml at all", feed(RiskEventType.OTHER)));
    }
}
