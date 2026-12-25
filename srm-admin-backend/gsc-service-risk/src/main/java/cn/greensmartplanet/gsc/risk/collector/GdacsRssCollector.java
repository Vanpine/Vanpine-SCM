package cn.greensmartplanet.gsc.risk.collector;

import cn.greensmartplanet.gsc.risk.config.RiskIntelProperties;
import cn.greensmartplanet.gsc.risk.enums.RiskEventType;
import cn.greensmartplanet.gsc.risk.support.ExternalIds;
import cn.greensmartplanet.gsc.risk.support.RiskIntelHttpClient;
import cn.greensmartplanet.gsc.risk.support.RiskIntelHttpClientFactory;
import cn.greensmartplanet.gsc.risk.support.Texts;
import cn.greensmartplanet.gsc.risk.support.Times;
import cn.greensmartplanet.gsc.risk.support.XmlSupport;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * GDACS 全球灾害预警 RSS 采集器（台风/洪水/地震/火山等，免 key）
 * <p>
 * 解析字段：external_id=guid（GDACS 事件号，如 EQ1582816，事件级稳定）、title、description、
 * link、published_at=pubDate、country=gdacs:country、alertlevel=gdacs:alertlevel。
 * <p>
 * 只保留「非临时」记录：GDACS 的 {@code gdacs:temporary=true} 是演练/测试事件。
 * 同一灾害的多次更新共用同一个 guid，靠 external_id 幂等只保留首条，避免每轮重复入库。
 *
 * @author gsc
 */
@Slf4j
@Component
public class GdacsRssCollector implements RiskEventCollector {

    /** 源编码 */
    public static final String SOURCE_CODE = "gdacs";

    /** GDACS 告警等级 → 严重度基线 */
    private static final int SEVERITY_RED = 90;
    private static final int SEVERITY_ORANGE = 70;
    private static final int SEVERITY_GREEN = 40;

    private final RiskIntelProperties properties;
    private final RiskIntelHttpClient httpClient;

    public GdacsRssCollector(RiskIntelProperties properties, RiskIntelHttpClientFactory httpClientFactory) {
        this.properties = properties;
        RiskIntelProperties.Basic config = properties.getSources().getGdacs();
        this.httpClient = httpClientFactory.create(SOURCE_CODE, config.getMinIntervalMillis(), false);
    }

    @Override
    public String sourceCode() {
        return SOURCE_CODE;
    }

    @Override
    public String sourceName() {
        return "GDACS 全球灾害预警 RSS";
    }

    @Override
    public CollectorBatch collect(String cursor) throws Exception {
        RiskIntelProperties.Basic config = properties.getSources().getGdacs();

        // 1. 拉 RSS（限频 + 重试在客户端内部）
        String xml = Texts.utf8(httpClient.get(config.getUrl()));

        // 2. 解析
        ParseResult result = parse(xml);
        log.info("[风险采集][{}] 解析完成：有效 {} 条，丢弃 {} 条", SOURCE_CODE,
                result.events().size(), result.skipped());
        return CollectorBatch.of(result.events(), result.skipped());
    }

    /**
     * 解析 GDACS RSS（静态方法便于本地样本单测）。
     *
     * @throws CollectorParseException XML 结构非法
     */
    static ParseResult parse(String xml) throws CollectorParseException {
        if (xml == null || xml.isBlank()) {
            return ParseResult.empty();
        }
        Document document;
        try {
            document = XmlSupport.parse(xml);
        } catch (Exception e) {
            throw new CollectorParseException("GDACS RSS 解析失败", e);
        }

        List<CollectedEvent> events = new ArrayList<>();
        int skipped = 0;
        for (Element item : XmlSupport.descendants(document, "item")) {
            CollectedEvent event = toEvent(item);
            if (event == null) {
                skipped++;
                continue;
            }
            events.add(event);
        }
        return ParseResult.of(events, skipped);
    }

    /** 单条 RSS item → 事件草稿；缺链接/标题/唯一编号直接丢弃 */
    private static CollectedEvent toEvent(Element item) {
        // 1. 跳过演练/测试事件
        if ("true".equalsIgnoreCase(Texts.trimToNull(XmlSupport.childText(item, "gdacs:temporary")))) {
            return null;
        }

        // 2. 必填校验：链接必须是 http(s)，标题不能为空
        String url = Texts.trimToNull(XmlSupport.childText(item, "link"));
        String title = Texts.trimToNull(XmlSupport.childText(item, "title"));
        if (!Texts.isHttpUrl(url) || title == null) {
            return null;
        }

        // 3. 唯一标识：guid（事件号）优先，退化为 eventid，再退化为链接
        String guid = Texts.firstNonBlank(
                XmlSupport.childText(item, "guid"),
                XmlSupport.childText(item, "gdacs:eventid"),
                url);
        String externalId = ExternalIds.prefixed("gdacs:", guid);
        if (externalId == null) {
            return null;
        }

        // 4. 灾害类型与告警等级
        String eventTypeCode = Texts.trimToNull(XmlSupport.childText(item, "gdacs:eventtype"));
        String alertLevel = Texts.trimToNull(XmlSupport.childText(item, "gdacs:alertlevel"));
        String country = Texts.trimToNull(XmlSupport.childText(item, "gdacs:country"));
        String severityText = Texts.trimToNull(XmlSupport.childText(item, "gdacs:severity"));
        String description = Texts.stripHtml(XmlSupport.childText(item, "description"));

        List<String> actors = new ArrayList<>(2);
        if (eventTypeCode != null) {
            actors.add("GDACS:" + eventTypeCode);
        }
        if (alertLevel != null) {
            actors.add("alert:" + alertLevel);
        }

        return CollectedEvent.builder()
                .externalId(externalId)
                .title(title)
                .summary(buildSummary(description, severityText))
                .url(url)
                .evidenceQuote(description == null ? title : Texts.truncate(description, 500))
                .publishedAt(Times.parseRfc1123(XmlSupport.childText(item, "pubDate")))
                .eventType(RiskEventType.WEATHER)
                .severity(severityOf(alertLevel))
                .confidence(new BigDecimal("0.950"))
                .countries(country == null ? List.of() : List.of(country))
                .actors(actors)
                .hsCodes(List.of())
                .routes(List.of())
                .ports(List.of())
                .build();
    }

    /** 告警等级 → 严重度基线 */
    static int severityOf(String alertLevel) {
        if (alertLevel == null) {
            return SEVERITY_GREEN;
        }
        return switch (alertLevel.trim().toLowerCase(Locale.ROOT)) {
            case "red" -> SEVERITY_RED;
            case "orange" -> SEVERITY_ORANGE;
            default -> SEVERITY_GREEN;
        };
    }

    /** 摘要：描述 + 量级信息（GDACS 把震级/风速放在 severity 文本里） */
    private static String buildSummary(String description, String severityText) {
        if (severityText == null) {
            return description;
        }
        return description == null ? severityText : description + "（" + severityText + "）";
    }
}
