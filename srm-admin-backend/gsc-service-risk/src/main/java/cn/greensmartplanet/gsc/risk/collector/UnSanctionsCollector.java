package cn.greensmartplanet.gsc.risk.collector;

import cn.greensmartplanet.gsc.risk.config.RiskIntelProperties;
import cn.greensmartplanet.gsc.risk.enums.RiskEventType;
import cn.greensmartplanet.gsc.risk.support.ExternalIds;
import cn.greensmartplanet.gsc.risk.support.RiskIntelHttpClient;
import cn.greensmartplanet.gsc.risk.support.RiskIntelHttpClientFactory;
import cn.greensmartplanet.gsc.risk.support.SeverityBaselines;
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

/**
 * 联合国安理会 consolidated 制裁名单 XML 采集器（免 key）
 * <p>
 * 名单是快照（约 2MB），无变更流；增量靠 external_id（DATAID）幂等。
 * <p>
 * 解析字段：external_id=DATAID、title=姓名字段拼接、summary=名单类型+参考号+说明摘要、
 * published_at=LISTED_ON、countries=NATIONALITY/VALUE、actors=UN_LIST_TYPE。
 * <p>
 * ⚠️ 原文链接：UN 的 XML 不提供逐条实体页面，这里统一指向官方 consolidated 名单页
 * （该页可检索到对应姓名），不伪造不存在的深链 —— 这一点在 PR 说明里作为已知偏离列出。
 *
 * @author gsc
 */
@Slf4j
@Component
public class UnSanctionsCollector implements RiskEventCollector {

    /** 源编码 */
    public static final String SOURCE_CODE = "un";

    /** 官方 consolidated 名单页（原文出处） */
    private static final String LIST_PAGE = "https://www.un.org/securitycouncil/content/un-sc-consolidated-list";

    private final RiskIntelProperties properties;
    private final RiskIntelHttpClient httpClient;

    public UnSanctionsCollector(RiskIntelProperties properties, RiskIntelHttpClientFactory httpClientFactory) {
        this.properties = properties;
        RiskIntelProperties.Snapshot config = properties.getSources().getUn();
        this.httpClient = httpClientFactory.create(SOURCE_CODE, config.getMinIntervalMillis(), true);
    }

    @Override
    public String sourceCode() {
        return SOURCE_CODE;
    }

    @Override
    public String sourceName() {
        return "UN Security Council Consolidated List";
    }

    @Override
    public CollectorBatch collect(String cursor) throws Exception {
        RiskIntelProperties.Snapshot config = properties.getSources().getUn();

        // 1. 下载全量 XML（bulk 读超时）
        String xml = Texts.utf8(httpClient.get(config.getUrl()));

        // 2. 解析
        ParseResult result = parse(xml);

        // 3. 单轮上限（0=不限）
        List<CollectedEvent> events = result.events();
        boolean truncated = false;
        int limit = config.getMaxRecordsPerRun();
        if (limit > 0 && events.size() > limit) {
            truncated = true;
            log.warn("[风险采集][{}] 单轮上限 {} 条，本轮丢弃 {} 条（下一轮继续）",
                    SOURCE_CODE, limit, events.size() - limit);
            events = events.subList(0, limit);
        }
        log.info("[风险采集][{}] 解析完成：有效 {} 条，丢弃 {} 条", SOURCE_CODE, events.size(), result.skipped());
        return new CollectorBatch(events, result.skipped(), null, truncated);
    }

    /**
     * 解析 consolidated XML（静态方法便于本地样本单测）。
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
            throw new CollectorParseException("UN consolidated XML 解析失败", e);
        }

        List<CollectedEvent> events = new ArrayList<>();
        int skipped = 0;
        // 1. 个人与实体两类节点，结构一致（DATAID/FIRST_NAME/LISTED_ON/COMMENTS1）
        for (String tag : List.of("INDIVIDUAL", "ENTITY")) {
            for (Element node : XmlSupport.descendants(document, tag)) {
                CollectedEvent event = toEvent(node);
                if (event == null) {
                    skipped++;
                    continue;
                }
                events.add(event);
            }
        }
        return ParseResult.of(events, skipped);
    }

    /** 单条名单记录 → 事件草稿；缺 DATAID 或姓名直接丢弃 */
    private static CollectedEvent toEvent(Element node) {
        // 1. 必填校验：DATAID 是幂等键，姓名为标题
        String dataId = Texts.trimToNull(XmlSupport.childText(node, "DATAID"));
        String name = buildName(node);
        if (dataId == null || name == null) {
            return null;
        }

        // 2. 名单属性
        String listType = Texts.trimToNull(XmlSupport.childText(node, "UN_LIST_TYPE"));
        String reference = Texts.trimToNull(XmlSupport.childText(node, "REFERENCE_NUMBER"));
        String comments = Texts.stripHtml(XmlSupport.childText(node, "COMMENTS1"));

        // 3. 国籍（可能多条）
        List<String> countries = new ArrayList<>();
        Element nationality = XmlSupport.childElements(node, "NATIONALITY").stream().findFirst().orElse(null);
        if (nationality != null) {
            countries.addAll(XmlSupport.childTexts(nationality, "VALUE"));
        }

        List<String> actors = new ArrayList<>(1);
        if (listType != null) {
            actors.add("UN-LIST:" + listType);
        }

        return CollectedEvent.builder()
                .externalId(ExternalIds.prefixed("un:", dataId))
                .title(name)
                .summary(buildSummary(listType, reference, comments))
                .url(LIST_PAGE)
                .evidenceQuote(comments == null ? name : Texts.truncate(comments, 500))
                .publishedAt(Times.parseDateOnly(XmlSupport.childText(node, "LISTED_ON")))
                .eventType(RiskEventType.SANCTION)
                .severity(Math.max(85, SeverityBaselines.of(RiskEventType.SANCTION)))
                .confidence(new BigDecimal("0.950"))
                .countries(countries)
                .actors(actors)
                .hsCodes(List.of())
                .routes(List.of())
                .ports(List.of())
                .build();
    }

    /** 姓名拼接：个人是 FIRST/SECOND/THIRD_NAME，实体只有 FIRST_NAME */
    private static String buildName(Element node) {
        StringBuilder sb = new StringBuilder();
        for (String tag : List.of("FIRST_NAME", "SECOND_NAME", "THIRD_NAME")) {
            String part = Texts.trimToNull(XmlSupport.childText(node, tag));
            if (part != null) {
                if (sb.length() > 0) {
                    sb.append(' ');
                }
                sb.append(part);
            }
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    /** 摘要：名单类型 + 参考号 + 说明 */
    private static String buildSummary(String listType, String reference, String comments) {
        StringBuilder sb = new StringBuilder();
        if (listType != null) {
            sb.append("名单：").append(listType).append("；");
        }
        if (reference != null) {
            sb.append("参考号：").append(reference).append("；");
        }
        if (comments != null) {
            sb.append("说明：").append(Texts.truncate(comments, 1000));
        }
        String summary = sb.toString().trim();
        return summary.isEmpty() ? null : summary;
    }
}
