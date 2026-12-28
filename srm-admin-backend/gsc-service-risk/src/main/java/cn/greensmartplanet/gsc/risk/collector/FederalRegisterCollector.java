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
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 美国联邦公报 API 采集器（出口管制/关税/商务部与财政部公告，免 key）
 * <p>
 * 增量口径：以「上次成功采集到的最新发布日期」为游标，只查该日期之后的文件
 * （首次运行按 lookback-hours 回看 48 小时）。同一文档编号靠 external_id 幂等。
 * <p>
 * 解析字段：external_id=document_number、title、summary=abstract、url=html_url、
 * published_at=publication_date、actors=agencies[].name、countries=US。
 *
 * @author gsc
 */
@Slf4j
@Component
public class FederalRegisterCollector implements RiskEventCollector {

    /** 源编码 */
    public static final String SOURCE_CODE = "federal_register";

    /** 联邦公报文件一律与美国监管相关，国家维度固定 */
    private static final String COUNTRY_US = "US";

    private final RiskIntelProperties properties;
    private final ObjectMapper objectMapper;
    private final RiskIntelHttpClient httpClient;

    public FederalRegisterCollector(RiskIntelProperties properties,
                                    ObjectMapper objectMapper,
                                    RiskIntelHttpClientFactory httpClientFactory) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        RiskIntelProperties.FederalRegister config = properties.getSources().getFederalRegister();
        this.httpClient = httpClientFactory.create(SOURCE_CODE, config.getMinIntervalMillis());
    }

    @Override
    public String sourceCode() {
        return SOURCE_CODE;
    }

    @Override
    public String sourceName() {
        return "US Federal Register API";
    }

    @Override
    public CollectorBatch collect(String cursor) throws Exception {
        RiskIntelProperties.FederalRegister config = properties.getSources().getFederalRegister();

        // 1. 计算发布日期下界：游标（上一轮见到的最大发布日期，含当天防漏发）优先，否则按回溯小时数
        LocalDate since = resolveSince(cursor, config.getLookbackHours());

        // 2. 拉一页（联邦公报默认按最新排序；单页 100 条已覆盖 30 分钟增量）
        String json = Texts.utf8(httpClient.get(buildRequestUrl(config, since)));

        // 3. 解析 + 计算下一轮游标
        ParseOutcome outcome = parse(json, objectMapper);
        log.info("[风险采集][{}] 解析完成：有效 {} 条，丢弃 {} 条，游标={}", SOURCE_CODE,
                outcome.result().events().size(), outcome.result().skipped(), outcome.maxPublicationDate());

        return new CollectorBatch(outcome.result().events(), outcome.result().skipped(),
                outcome.maxPublicationDate() == null ? since.toString() : outcome.maxPublicationDate().toString(),
                false);
    }

    /** 发布日期下界：上次游标（含当天，防漏发）否则当前时间倒推 lookbackHours */
    static LocalDate resolveSince(String cursor, int lookbackHours) {
        if (cursor != null && !cursor.isBlank()) {
            try {
                return LocalDate.parse(cursor.trim());
            } catch (Exception e) {
                // 游标被人工改坏时退回按时间回溯，不让整条采集线因脏游标停摆
                log.warn("[风险采集][{}] 游标非法（{}），改用回溯 {} 小时", SOURCE_CODE, cursor, lookbackHours);
            }
        }
        return LocalDateTime.now().minusHours(Math.max(lookbackHours, 1)).toLocalDate();
    }

    /** 组装请求地址（联邦公报的数组参数必须编码成 conditions%5B...%5D） */
    String buildRequestUrl(RiskIntelProperties.FederalRegister config, LocalDate since) {
        StringBuilder sb = new StringBuilder(config.getUrl());
        sb.append("?per_page=").append(Math.min(Math.max(config.getPerPage(), 1), 100));
        sb.append("&order=newest");
        sb.append("&format=json");
        for (String agency : config.getAgencies()) {
            sb.append("&conditions%5Bagencies%5D%5B%5D=").append(agency);
        }
        for (String type : config.getTypes()) {
            sb.append("&conditions%5Btype%5D%5B%5D=").append(type);
        }
        sb.append("&conditions%5Bpublication_date%5D%5Bgte%5D=").append(since);
        for (String field : List.of("document_number", "title", "abstract", "html_url",
                "publication_date", "type", "agencies")) {
            sb.append("&fields%5B%5D=").append(field);
        }
        return sb.toString();
    }

    /**
     * 解析联邦公报响应（静态方法便于本地样本单测）。
     *
     * @return 有效事件 + 丢弃数 + 本批最大发布日期（作为下一轮游标）
     */
    static ParseOutcome parse(String json, ObjectMapper objectMapper) throws CollectorParseException {
        if (json == null || json.isBlank()) {
            return new ParseOutcome(ParseResult.empty(), null);
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(json);
        } catch (Exception e) {
            throw new CollectorParseException("联邦公报 JSON 解析失败", e);
        }
        JsonNode results = root.path("results");
        if (!results.isArray()) {
            return new ParseOutcome(ParseResult.empty(), null);
        }

        List<CollectedEvent> events = new ArrayList<>(results.size());
        int skipped = 0;
        LocalDate maxDate = null;
        for (JsonNode row : results) {
            CollectedEvent event = toEvent(row);
            if (event == null) {
                skipped++;
                continue;
            }
            events.add(event);
            LocalDateTime publishedAt = Times.parseDateOnly(row.path("publication_date").asText(null));
            LocalDate date = publishedAt == null ? null : publishedAt.toLocalDate();
            if (date != null && (maxDate == null || date.isAfter(maxDate))) {
                maxDate = date;
            }
        }
        return new ParseOutcome(ParseResult.of(events, skipped), maxDate);
    }

    /** 单条文档 → 事件草稿；缺文档编号或原文链接直接丢弃 */
    private static CollectedEvent toEvent(JsonNode row) {
        // 1. 必填校验
        String documentNumber = Texts.trimToNull(row.path("document_number").asText(null));
        String url = Texts.trimToNull(row.path("html_url").asText(null));
        String title = Texts.trimToNull(row.path("title").asText(null));
        if (documentNumber == null || !Texts.isHttpUrl(url) || title == null) {
            return null;
        }

        // 2. 时间：publication_date 只有日期，按当天 00:00
        LocalDateTime publishedAt = Times.parseDateOnly(row.path("publication_date").asText(null));

        // 3. 摘要与行为体
        String abstractText = Texts.trimToNull(row.path("abstract").asText(null));
        String docType = Texts.trimToNull(row.path("type").asText(null));
        List<String> actors = new ArrayList<>();
        for (JsonNode agency : row.path("agencies")) {
            String name = Texts.trimToNull(agency.path("name").asText(null));
            if (name != null) {
                actors.add(name);
            }
        }
        if (docType != null) {
            actors.add("FR:" + docType);
        }

        // 4. 类型：标题+摘要关键词归类；联邦公报刊物至少是政策，兜底 POLICY
        String classifyText = abstractText == null ? title : title + " " + abstractText;
        RiskEventType type = EventTypeClassifier.classify(classifyText, RiskEventType.POLICY);

        return CollectedEvent.builder()
                .externalId(ExternalIds.prefixed("fr:", documentNumber))
                .title(title)
                .summary(abstractText == null ? null : Texts.truncate(abstractText, 2000))
                .url(url)
                .evidenceQuote(abstractText == null ? title : Texts.truncate(abstractText, 500))
                .publishedAt(publishedAt)
                .eventType(type)
                .severity(SeverityScorer.score(type, classifyText))
                .confidence(new BigDecimal("0.900"))
                .countries(List.of(COUNTRY_US))
                .actors(actors)
                .hsCodes(List.of())
                .routes(List.of())
                .ports(List.of())
                .build();
    }

    /** 解析产物：事件 + 下一轮游标 */
    record ParseOutcome(ParseResult result, LocalDate maxPublicationDate) {
    }
}
