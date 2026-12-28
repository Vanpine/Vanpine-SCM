package cn.greensmartplanet.gsc.risk.collector;

import cn.greensmartplanet.gsc.risk.config.RiskIntelProperties;
import cn.greensmartplanet.gsc.risk.enums.RiskEventType;
import cn.greensmartplanet.gsc.risk.support.EventTypeClassifier;
import cn.greensmartplanet.gsc.risk.support.ExternalIds;
import cn.greensmartplanet.gsc.risk.support.RiskIntelHttpClient;
import cn.greensmartplanet.gsc.risk.support.RiskIntelHttpClientFactory;
import cn.greensmartplanet.gsc.risk.support.SeverityScorer;
import cn.greensmartplanet.gsc.risk.support.Times;
import cn.greensmartplanet.gsc.risk.support.Texts;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * GDELT 2.0 DOC API 采集器（全球新闻事件，免 key）
 * <p>
 * ⚠️ 实测结论（2026-12-26，一整轮压测后确认）：该源对出口 IP 有一个**未公开的请求配额**，
 * 按请求数累计；用超之后持续返回 429，静默 6 分钟也不恢复（恢复是小时级的）。
 * 官方文档写的「1 请求 / 5 秒」并不是真实约束：
 * <ul>
 *   <li>调大间隔（6s / 20s / 30s）不能消除 429；</li>
 *   <li>简化 query（单词、两词 OR、带引号短语、七项 OR）全部出现过 429；</li>
 *   <li>重试只会**更快耗尽配额**，不会提高成功率。</li>
 * </ul>
 * 所以这里的策略是「少打、不重试」：
 * <ol>
 *   <li>{@code max-attempts} 默认 1 —— 单轮只发一次请求，失败就交给下一个 15 分钟周期；</li>
 *   <li>单轮失败不影响下一轮：{@code timespan=1d} 保证失败轮的数据窗口会被后续成功轮
 *       重新覆盖，靠外部 ID（文章 URL）幂等去重，不会丢数据；</li>
 *   <li>若长期仍是 0 产出，说明该 IP 配额已被限死，需换新闻源，或改走 GDELT 批量导出文件
 *       {@code data.gdeltproject.org/gdeltv2/*.export.CSV.zip}（实测 200 / 1 秒 / 无配额，
 *       但导出文件不含新闻标题，事件流会失去可读性）。</li>
 * </ol>
 * 解析字段：external_id=文章 URL（同文章 URL 稳定唯一）、title、url、published_at=seendate、
 * countries=sourcecountry、actors=domain/lang。GDELT artlist 不返回正文，
 * summary 留空，evidence_quote 暂用标题——Phase 1 抓原文后由抽取服务补全引用。
 *
 * @author gsc
 */
@Slf4j
@Component
public class GdeltDocCollector implements RiskEventCollector {

    /** 源编码（与 risk_intel_source.source_code 一致） */
    public static final String SOURCE_CODE = "gdelt";

    private final RiskIntelProperties properties;
    private final ObjectMapper objectMapper;
    private final RiskIntelHttpClient httpClient;

    public GdeltDocCollector(RiskIntelProperties properties,
                             ObjectMapper objectMapper,
                             RiskIntelHttpClientFactory httpClientFactory) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        RiskIntelProperties.Gdelt config = properties.getSources().getGdelt();
        // 重试参数走 GDELT 专属配置：它的 429 成簇出现，需把单轮尝试在 15 分钟周期里摊开
        this.httpClient = httpClientFactory.create(SOURCE_CODE, config.getMinIntervalMillis(),
                config.getMaxAttempts(), config.getBackoffBaseMillis(), config.getBackoffMaxMillis());
    }

    @Override
    public String sourceCode() {
        return SOURCE_CODE;
    }

    @Override
    public String sourceName() {
        return "GDELT 2.0 DOC API";
    }

    @Override
    public CollectorBatch collect(String cursor) throws Exception {
        RiskIntelProperties.Gdelt config = properties.getSources().getGdelt();

        // 1. 拼请求（DOC API：query / mode=artlist / format=json / timespan）
        String requestUrl = buildRequestUrl(config);

        // 2. 一次 GET（内部已做限频与 429 退避重试）
        String json = Texts.utf8(httpClient.get(requestUrl));

        // 3. 解析（限流时 GDELT 返回纯文本，解析层会抛 CollectorParseException）
        ParseResult result = parse(json, objectMapper);
        log.info("[风险采集][{}] 解析完成：有效 {} 条，丢弃 {} 条", SOURCE_CODE,
                result.events().size(), result.skipped());
        return CollectorBatch.of(result.events(), result.skipped());
    }

    /** 组装 DOC API 地址（静态方法便于单测断言） */
    static String buildRequestUrl(RiskIntelProperties.Gdelt config) {
        String query = config.getQuery() == null ? "" : config.getQuery().trim();
        return config.getUrl()
                + "?query=" + encodeQuery(query)
                + "&mode=artlist"
                + "&format=json"
                + "&maxrecords=" + Math.min(Math.max(config.getMaxRecords(), 1), 250)
                + "&timespan=" + encodeQuery(config.getTimespan())
                + "&sort=datedesc";
    }

    /**
     * DOC API 的 query 参数不能整体做 URL 编码（会把 GDELT 的引号、OR 语法一起编码掉），
     * 这里只转义分隔符，保留 {@code "} 等语法符号。
     */
    static String encodeQuery(String value) {
        return value
                .replace("%", "%25")
                .replace(" ", "%20")
                .replace("\"", "%22")
                .replace("#", "%23")
                .replace("&", "%26")
                .replace("+", "%2B")
                .replace(",", "%2C");
    }

    /**
     * 解析 DOC API 响应（静态方法便于用本地样本单测，不打真实外网）。
     *
     * @throws CollectorParseException 响应不是 JSON（限流文本/网关错误页）
     */
    static ParseResult parse(String json, ObjectMapper objectMapper) throws CollectorParseException {
        if (json == null || json.isBlank()) {
            return ParseResult.empty();
        }
        if (!json.trim().startsWith("{")) {
            // 限流时返回 "Please limit requests to one every 5 seconds..."，不带用户数据
            throw new CollectorParseException("GDELT 非 JSON 响应：" + Texts.abbreviate(json, 120));
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(json);
        } catch (Exception e) {
            throw new CollectorParseException("GDELT JSON 解析失败", e);
        }
        JsonNode articles = root.path("articles");
        if (!articles.isArray()) {
            // 无匹配结果时 GDELT 返回不含 articles 的文档，属于正常空结果
            return ParseResult.empty();
        }

        List<CollectedEvent> events = new ArrayList<>(articles.size());
        int skipped = 0;
        for (JsonNode article : articles) {
            CollectedEvent event = toEvent(article);
            if (event == null) {
                skipped++;
                continue;
            }
            events.add(event);
        }
        return ParseResult.of(events, skipped);
    }

    /** 单篇新闻 → 事件草稿；缺链接或标题直接丢弃（规格 §14 强制原文链接） */
    private static CollectedEvent toEvent(JsonNode article) {
        // 1. 必填校验：URL 必须是 http(s) 绝对地址，标题不能为空
        String url = Texts.trimToNull(article.path("url").asText(null));
        String title = Texts.trimToNull(article.path("title").asText(null));
        if (!Texts.isHttpUrl(url) || title == null) {
            return null;
        }

        // 2. 时间：seendate 是 UTC，换算到系统时区
        LocalDateTime publishedAt = Times.parseGdelt(article.path("seendate").asText(null));

        // 3. 国家与发布方：sourcecountry 是英文国名，domain/language 作为行为体
        String country = Texts.trimToNull(article.path("sourcecountry").asText(null));
        String domain = Texts.trimToNull(article.path("domain").asText(null));
        String language = Texts.trimToNull(article.path("language").asText(null));

        // 4. 类型：Phase 0 关键词粗分类，识别不到按 OTHER（Phase 1 由抽取服务替换）
        RiskEventType type = EventTypeClassifier.classify(title, RiskEventType.OTHER);

        return CollectedEvent.builder()
                .externalId(ExternalIds.stable(url))
                .title(title)
                .summary(null)
                .url(url)
                .evidenceQuote(title)
                .publishedAt(publishedAt)
                .eventType(type)
                .severity(SeverityScorer.score(type, title))
                .confidence(new BigDecimal("0.700"))
                .countries(country == null ? List.of() : List.of(country))
                .actors(actorList(domain, language))
                .hsCodes(List.of())
                .routes(List.of())
                .ports(List.of())
                .build();
    }

    /** 行为体：发布域名 + 语种（便于后续筛中文/英文源） */
    private static List<String> actorList(String domain, String language) {
        List<String> actors = new ArrayList<>(2);
        if (domain != null) {
            actors.add(domain);
        }
        if (language != null) {
            actors.add("lang:" + language);
        }
        return actors;
    }

}
