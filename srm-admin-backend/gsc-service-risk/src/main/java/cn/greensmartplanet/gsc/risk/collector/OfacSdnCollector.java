package cn.greensmartplanet.gsc.risk.collector;

import cn.greensmartplanet.gsc.risk.config.RiskIntelProperties;
import cn.greensmartplanet.gsc.risk.enums.RiskEventType;
import cn.greensmartplanet.gsc.risk.support.ExternalIds;
import cn.greensmartplanet.gsc.risk.support.RiskIntelHttpClient;
import cn.greensmartplanet.gsc.risk.support.RiskIntelHttpClientFactory;
import cn.greensmartplanet.gsc.risk.support.SeverityBaselines;
import cn.greensmartplanet.gsc.risk.support.Texts;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.springframework.stereotype.Component;

import java.io.Reader;
import java.io.StringReader;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 美国 OFAC SDN 名单 CSV 采集器（免 key）
 * <p>
 * 这里采的是「制裁名单状态」：SDN.CSV 无发布日期、无变更流，每次都是全量快照（约 6MB / 1.6 万行）。
 * 增量靠入库幂等键 {@code (source_id, external_id=ofac-sdn:<ent_num>)} 完成：
 * 首轮把存量名单全量转成 SANCTION 事件，之后每轮只有新被列名的实体才会真实新增。
 * <p>
 * 解析字段：external_id=ent_num、title=SDN_Name、summary=Program+SDN_Type+Remarks、
 * url=OFAC 官方检索页 Details.aspx?id=ent_num、actors=Program/SDN_Type。
 * SDN.CSV 无表头，列序固定（ent_num, SDN_Name, SDN_Type, Program, Title, Call_Sign,
 * Vess_type, Tonnage, GRT, Vess_flag, Vess_owner, Remarks），空值用 {@code -0-} 表示。
 *
 * @author gsc
 */
@Slf4j
@Component
public class OfacSdnCollector implements RiskEventCollector {

    /** 源编码 */
    public static final String SOURCE_CODE = "ofac";

    /** OFAC 官方检索页（按 ent_num 可定位到单条记录，作为原文链接） */
    private static final String DETAIL_URL = "https://sanctionssearch.ofac.treas.gov/Details.aspx?id=";

    /** SDN.CSV 列数（无表头，按下标取） */
    private static final int COLUMNS = 12;
    private static final int COL_ENT_NUM = 0;
    private static final int COL_NAME = 1;
    private static final int COL_TYPE = 2;
    private static final int COL_PROGRAM = 3;
    private static final int COL_REMARKS = 11;

    private final RiskIntelProperties properties;
    private final RiskIntelHttpClient httpClient;

    public OfacSdnCollector(RiskIntelProperties properties, RiskIntelHttpClientFactory httpClientFactory) {
        this.properties = properties;
        RiskIntelProperties.Snapshot config = properties.getSources().getOfac();
        // 全量名单下载用 bulk 读超时，避免被全局读超时截断
        this.httpClient = httpClientFactory.create(SOURCE_CODE, config.getMinIntervalMillis(), true);
    }

    @Override
    public String sourceCode() {
        return SOURCE_CODE;
    }

    @Override
    public String sourceName() {
        return "OFAC SDN CSV";
    }

    @Override
    public CollectorBatch collect(String cursor) throws Exception {
        RiskIntelProperties.Snapshot config = properties.getSources().getOfac();

        // 1. 下载全量 CSV（限频 + 重试在客户端内部；重定向到 S3 由 HTTP 客户端处理）
        String csv = Texts.utf8(httpClient.get(config.getUrl()));

        // 2. 解析
        ParseResult result = parse(csv);

        // 3. 单轮条数上限（0=不限）：被截断的条数打日志，下一轮继续靠幂等补齐
        List<CollectedEvent> events = result.events();
        boolean truncated = false;
        int limit = config.getMaxRecordsPerRun();
        if (limit > 0 && events.size() > limit) {
            truncated = true;
            log.warn("[风险采集][{}] 单轮上限 {} 条，本轮丢弃 {} 条（下一轮继续，不会静默丢失）",
                    SOURCE_CODE, limit, events.size() - limit);
            events = events.subList(0, limit);
        }
        log.info("[风险采集][{}] 解析完成：有效 {} 条，丢弃 {} 条，truncated={}", SOURCE_CODE,
                events.size(), result.skipped(), truncated);
        return new CollectorBatch(events, result.skipped(), null, truncated);
    }

    /**
     * 解析 SDN.CSV（静态方法便于本地样本单测）。
     * <p>用 commons-csv 而不是 split(",")：Remarks 里含逗号、引号与分号。
     */
    static ParseResult parse(String csv) throws CollectorParseException {
        if (csv == null || csv.isBlank()) {
            return ParseResult.empty();
        }
        List<CollectedEvent> events = new ArrayList<>();
        int skipped = 0;
        try (Reader reader = new StringReader(csv);
             CSVParser parser = CSVFormat.DEFAULT.builder()
                     .setIgnoreEmptyLines(true)
                     .setTrim(true)
                     .build()
                     .parse(reader)) {
            for (CSVRecord record : parser) {
                CollectedEvent event = toEvent(record);
                if (event == null) {
                    skipped++;
                    continue;
                }
                events.add(event);
            }
        } catch (Exception e) {
            throw new CollectorParseException("OFAC SDN CSV 解析失败", e);
        }
        return ParseResult.of(events, skipped);
    }

    /** 单行 SDN → 事件草稿；缺 ent_num 或名称直接丢弃（无编号无法幂等） */
    private static CollectedEvent toEvent(CSVRecord record) {
        if (record.size() < COLUMNS) {
            return null;
        }
        String entNum = Texts.trimToNull(record.get(COL_ENT_NUM));
        String name = Texts.trimToNull(record.get(COL_NAME));
        if (entNum == null || name == null) {
            return null;
        }

        String sdnType = normalizePlaceholder(record.get(COL_TYPE));
        String program = normalizePlaceholder(record.get(COL_PROGRAM));
        String remarks = normalizePlaceholder(record.get(COL_REMARKS));

        List<String> actors = new ArrayList<>(2);
        if (program != null) {
            actors.add(program);
        }
        if (sdnType != null) {
            actors.add(sdnType);
        }

        return CollectedEvent.builder()
                .externalId(ExternalIds.prefixed("ofac-sdn:", entNum))
                .title(name)
                .summary(buildSummary(program, sdnType, remarks))
                .url(DETAIL_URL + entNum)
                .evidenceQuote(remarks == null ? name : Texts.truncate(remarks, 500))
                .publishedAt(null) // 名单快照没有发布时间，入库时回填采集时间
                .eventType(RiskEventType.SANCTION)
                .severity(Math.max(85, SeverityBaselines.of(RiskEventType.SANCTION)))
                .confidence(new BigDecimal("0.950"))
                .countries(List.of())
                .actors(actors)
                .hsCodes(List.of())
                .routes(List.of())
                .ports(List.of())
                .build();
    }

    /** SDN.CSV 用 "-0-" 表示空值 */
    private static String normalizePlaceholder(String value) {
        String trimmed = Texts.trimToNull(value);
        return trimmed == null || "-0-".equals(trimmed) ? null : trimmed;
    }

    /** 摘要：制裁项目 + 实体类型 + 备注 */
    private static String buildSummary(String program, String sdnType, String remarks) {
        StringBuilder sb = new StringBuilder();
        if (program != null) {
            sb.append("制裁项目：").append(program).append("；");
        }
        if (sdnType != null) {
            sb.append("类型：").append(sdnType).append("；");
        }
        if (remarks != null) {
            sb.append("备注：").append(Texts.truncate(remarks, 1000));
        }
        String summary = sb.toString().trim();
        return summary.isEmpty() ? null : summary;
    }
}
