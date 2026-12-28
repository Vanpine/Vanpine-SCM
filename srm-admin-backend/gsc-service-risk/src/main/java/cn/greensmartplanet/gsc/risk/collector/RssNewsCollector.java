package cn.greensmartplanet.gsc.risk.collector;

import cn.greensmartplanet.gsc.risk.config.RiskIntelProperties;
import cn.greensmartplanet.gsc.risk.enums.RiskEventType;
import cn.greensmartplanet.gsc.risk.support.CountryNormalizer;
import cn.greensmartplanet.gsc.risk.support.EventTypeClassifier;
import cn.greensmartplanet.gsc.risk.support.ExternalIds;
import cn.greensmartplanet.gsc.risk.client.RiskIntelHttpClient;
import cn.greensmartplanet.gsc.risk.support.SeverityScorer;
import cn.greensmartplanet.gsc.risk.support.Texts;
import cn.greensmartplanet.gsc.risk.support.Times;
import cn.greensmartplanet.gsc.risk.support.XmlSupport;
import lombok.extern.slf4j.Slf4j;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 通用 RSS 新闻采集器（航运 / 供应链 / 贸易垂直媒体）
 * <p>
 * 为什么需要它：GDELT DOC API 实测对本服务的出口 IP 有未公开的请求配额，用超后长时间 429
 * （同一时段从阿里云服务器打也是 429），无法作为稳定新闻来源。RSS 源没有配额、单次 1 秒内
 * 返回，且都是供应链直接相关的垂直媒体。
 * <p>
 * 一个类服务多个源：每个源只是 URL 与兜底事件类型不同，复制成 N 个类没有价值。
 * 由 {@code RiskIntelCollectServiceImpl} 按配置的 news-feeds 列表逐个装配（{@link #sourceCode()} 各不相同）。
 * <p>
 * ⚠️ RSS 没有国家字段，{@code countries} 由 {@link CountryNormalizer#scanCountries} 从
 * 标题+摘要里扫出来 —— 是启发式匹配，不做实体消歧，会有少量假阳性。
 *
 * @author gsc
 */
@Slf4j
public class RssNewsCollector implements RiskEventCollector {

    /** 新闻类事件没有官方严重度，用「源信号可信度」表达：媒体转载不等同于官方公告 */
    private static final BigDecimal CONFIDENCE = new BigDecimal("0.750");

    private final RiskIntelProperties.RssFeed config;
    private final RiskIntelHttpClient httpClient;

    public RssNewsCollector(RiskIntelProperties.RssFeed config, RiskIntelHttpClient httpClient) {
        this.config = config;
        this.httpClient = httpClient;
    }

    @Override
    public String sourceCode() {
        return config.getCode();
    }

    @Override
    public String sourceName() {
        return config.getName();
    }

    @Override
    public CollectorBatch collect(String cursor) throws Exception {
        // 1. 拉 RSS（限频 + 重试在客户端内部）
        String xml = Texts.utf8(httpClient.get(config.getUrl()));

        // 2. 解析
        ParseResult result = parse(xml, config);
        log.info("[风险采集][{}] 解析完成：有效 {} 条，丢弃 {} 条", sourceCode(),
                result.events().size(), result.skipped());
        return CollectorBatch.of(result.events(), result.skipped());
    }

    /**
     * 解析 RSS 2.0（静态方法便于本地样本单测）。
     *
     * @throws CollectorParseException XML 结构非法
     */
    static ParseResult parse(String xml, RiskIntelProperties.RssFeed config) throws CollectorParseException {
        if (xml == null || xml.isBlank()) {
            return ParseResult.empty();
        }
        Document document;
        try {
            document = XmlSupport.parse(xml);
        } catch (Exception e) {
            throw new CollectorParseException(config.getCode() + " RSS 解析失败", e);
        }

        List<CollectedEvent> events = new ArrayList<>();
        int skipped = 0;
        for (Element item : XmlSupport.descendants(document, "item")) {
            CollectedEvent event = toEvent(item, config);
            if (event == null) {
                skipped++;
                continue;
            }
            events.add(event);
        }
        return ParseResult.of(events, skipped);
    }

    /** 单条 RSS item → 事件草稿；缺链接或标题直接丢弃 */
    private static CollectedEvent toEvent(Element item, RiskIntelProperties.RssFeed config) {
        // 1. 必填校验：链接必须是 http(s)，标题不能为空
        String url = Texts.trimToNull(XmlSupport.childText(item, "link"));
        String title = Texts.trimToNull(XmlSupport.childText(item, "title"));
        if (!Texts.isHttpUrl(url) || title == null) {
            return null;
        }

        // 2. 唯一标识：guid 优先（WordPress 系源稳定给出），退化为链接
        String guid = Texts.firstNonBlank(XmlSupport.childText(item, "guid"), url);
        String externalId = ExternalIds.prefixed(config.getCode() + ":", guid);
        if (externalId == null) {
            return null;
        }

        // 3. 正文素材：摘要去 HTML 标签后同时用于分类与国家识别
        String description = Texts.stripHtml(XmlSupport.childText(item, "description"));
        String text = description == null ? title : title + " " + description;

        // 4. 事件类型：按关键词规则判，识别不出就用该源的兜底类型
        RiskEventType eventType = EventTypeClassifier.classify(text, config.getFallbackType());

        // 5. 国家：RSS 无国家字段，从正文扫出来，否则事件上不了地图
        List<String> countries = CountryNormalizer.scanCountries(text);

        // 6. 分类标签留作 actors，便于回溯该条命中了哪条规则
        List<String> actors = new ArrayList<>(2);
        actors.add("RSS:" + config.getCode());

        return CollectedEvent.builder()
                .externalId(externalId)
                .title(Texts.truncate(title, 512))
                .summary(description == null ? null : Texts.truncate(description, 1000))
                .url(url)
                .evidenceQuote(description == null ? title : Texts.truncate(description, 500))
                .publishedAt(Times.parseRfc1123(XmlSupport.childText(item, "pubDate")))
                .eventType(eventType)
                .severity(SeverityScorer.score(eventType, text))
                .confidence(CONFIDENCE)
                .countries(countries)
                .actors(actors)
                .hsCodes(List.of())
                .routes(List.of())
                .ports(List.of())
                .build();
    }
}
