package cn.greensmartplanet.gsc.risk.collector;

import cn.greensmartplanet.gsc.risk.config.RiskIntelProperties;
import cn.greensmartplanet.gsc.risk.enums.RiskEventType;
import cn.greensmartplanet.gsc.risk.support.ExternalIds;
import cn.greensmartplanet.gsc.risk.support.RiskIntelHttpClient;
import cn.greensmartplanet.gsc.risk.support.RiskIntelHttpClientFactory;
import cn.greensmartplanet.gsc.risk.support.SeverityBaselines;
import cn.greensmartplanet.gsc.risk.support.Texts;
import cn.greensmartplanet.gsc.risk.support.Times;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * OpenSanctions 全球制裁数据集采集器（免 key）
 * <p>
 * 两级拉取，避免每小时重复下载约 70MB 的全量 CSV：
 * <ol>
 *   <li>先读 {@code index.json}（约 7KB）拿数据集版本 {@code updated_at} 与资源地址；</li>
 *   <li>版本与上次游标一致 → 直接跳过本轮；不一致才下载 {@code targets.simple.csv}。</li>
 * </ol>
 * 事件口径：只把「最近有变更」的实体转成事件（{@code last_change} 在游标之后，
 * 首次运行按 change-lookback-days 回看），避免把十万级存量名单全部灌进事件流。
 * <p>
 * 解析字段：external_id=实体 id、title=name、url=OpenSanctions 实体页、
 * published_at=last_change、countries=countries、actors=schema/program_ids。
 *
 * @author gsc
 */
@Slf4j
@Component
public class OpenSanctionsCollector implements RiskEventCollector {

    /** 源编码 */
    public static final String SOURCE_CODE = "opensanctions";

    /** 实体页前缀（官方页面，逐条可打开） */
    private static final String ENTITY_URL = "https://www.opensanctions.org/entities/";

    private final RiskIntelProperties properties;
    private final ObjectMapper objectMapper;
    private final RiskIntelHttpClient httpClient;

    public OpenSanctionsCollector(RiskIntelProperties properties,
                                  ObjectMapper objectMapper,
                                  RiskIntelHttpClientFactory httpClientFactory) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        RiskIntelProperties.OpenSanctions config = properties.getSources().getOpensanctions();
        this.httpClient = httpClientFactory.create(SOURCE_CODE, config.getMinIntervalMillis(), true);
    }

    @Override
    public String sourceCode() {
        return SOURCE_CODE;
    }

    @Override
    public String sourceName() {
        return "OpenSanctions datasets";
    }

    @Override
    public CollectorBatch collect(String cursor) throws Exception {
        RiskIntelProperties.OpenSanctions config = properties.getSources().getOpensanctions();

        // 1. 读索引：拿版本与资源地址
        String indexJson = Texts.utf8(httpClient.get(config.getIndexUrl()));
        JsonNode index;
        try {
            index = objectMapper.readTree(indexJson);
        } catch (Exception e) {
            throw new CollectorParseException("OpenSanctions index.json 解析失败", e);
        }
        String version = Texts.trimToNull(index.path("updated_at").asText(null));
        String csvUrl = findResourceUrl(index, config.getTargetResource());

        // 2. 版本未变：不下载全量 CSV（省带宽，尊重免费数据集）
        if (cursor != null && version != null && cursor.equals(version)) {
            log.info("[风险采集][{}] 数据集版本未变（{}），本轮跳过下载", SOURCE_CODE, version);
            return new CollectorBatch(List.of(), 0, version, false);
        }
        if (csvUrl == null) {
            throw new CollectorParseException("OpenSanctions 索引中缺少资源：" + config.getTargetResource());
        }

        // 3. 变更下界：游标（留 1 天重叠防边界漏数）或首次回看窗口
        LocalDateTime changedSince = resolveChangedSince(cursor, config.getChangeLookbackDays());

        // 4. 下载全量 CSV 并流式解析（不整体转字符串，控制内存）
        byte[] csv = httpClient.get(csvUrl);
        ParseResult result;
        try (InputStream in = new ByteArrayInputStream(csv)) {
            result = parse(in, changedSince);
        }

        // 5. 单轮条数上限（0=不限）
        List<CollectedEvent> events = result.events();
        boolean truncated = false;
        int limit = config.getMaxRecordsPerRun();
        if (limit > 0 && events.size() > limit) {
            truncated = true;
            log.warn("[风险采集][{}] 单轮上限 {} 条，本轮丢弃 {} 条（下一轮继续）",
                    SOURCE_CODE, limit, events.size() - limit);
            events = events.subList(0, limit);
        }
        log.info("[风险采集][{}] 解析完成：有效 {} 条，跳过 {} 条，版本={}", SOURCE_CODE,
                events.size(), result.skipped(), version);
        return new CollectorBatch(events, result.skipped(), version, truncated);
    }

    /** 从 index.json 的 resources 里找目标资源地址 */
    static String findResourceUrl(JsonNode index, String resourceName) {
        for (JsonNode resource : index.path("resources")) {
            String name = Texts.trimToNull(resource.path("name").asText(null));
            String url = Texts.trimToNull(resource.path("url").asText(null));
            if (resourceName.equals(name) && url != null) {
                return url;
            }
        }
        return null;
    }

    /** 变更下界：游标优先（减 1 天重叠），否则按回看天数 */
    static LocalDateTime resolveChangedSince(String cursor, int lookbackDays) {
        LocalDateTime parsed = Times.parseIsoLocal(cursor);
        if (parsed != null) {
            return parsed.minusDays(1);
        }
        return LocalDateTime.now().minusDays(Math.max(lookbackDays, 1));
    }

    /**
     * 解析 targets.simple.csv（流式，静态方法便于本地样本单测）。
     *
     * @param in            CSV 输入流
     * @param changedSince  变更下界，早于该时间且无更新时间的记录跳过
     */
    static ParseResult parse(InputStream in, LocalDateTime changedSince) throws CollectorParseException {
        if (in == null) {
            return ParseResult.empty();
        }
        List<CollectedEvent> events = new ArrayList<>();
        int skipped = 0;
        try (Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8);
             CSVParser parser = CSVFormat.DEFAULT.builder()
                     .setHeader()
                     .setSkipHeaderRecord(true)
                     .setIgnoreEmptyLines(true)
                     .build()
                     .parse(reader)) {
            for (CSVRecord record : parser) {
                // 1. 变更时间：last_change 优先，缺失时退回 first_seen
                String changedText = Texts.firstNonBlank(record.get("last_change"), record.get("first_seen"));
                LocalDateTime changedAt = Times.parseIsoLocal(changedText);
                if (changedAt == null || changedAt.isBefore(changedSince)) {
                    skipped++;
                    continue;
                }
                CollectedEvent event = toEvent(record, changedAt);
                if (event == null) {
                    skipped++;
                    continue;
                }
                events.add(event);
            }
        } catch (Exception e) {
            throw new CollectorParseException("OpenSanctions targets.simple.csv 解析失败", e);
        }
        return ParseResult.of(events, skipped);
    }

    /** 单条实体 → 事件草稿；缺 id 或名称直接丢弃 */
    private static CollectedEvent toEvent(CSVRecord record, LocalDateTime changedAt) {
        String id = Texts.trimToNull(record.get("id"));
        String name = Texts.trimToNull(record.get("name"));
        if (id == null || name == null) {
            return null;
        }

        String schema = Texts.trimToNull(record.get("schema"));
        String dataset = Texts.trimToNull(record.get("dataset"));
        String programIds = Texts.trimToNull(record.get("program_ids"));
        String sanctions = Texts.trimToNull(record.get("sanctions"));

        // 行为体：实体类型（Person/Organization/Vessel）+ 制裁项目
        List<String> actors = new ArrayList<>();
        if (schema != null) {
            actors.add(schema);
        }
        actors.addAll(splitValues(programIds));

        return CollectedEvent.builder()
                .externalId(ExternalIds.prefixed("opensanctions:", id))
                .title(name)
                .summary(buildSummary(dataset, programIds, sanctions))
                .url(ENTITY_URL + id + "/")
                .evidenceQuote(sanctions == null ? name : Texts.truncate(sanctions, 500))
                .publishedAt(changedAt)
                .eventType(RiskEventType.SANCTION)
                .severity(Math.max(85, SeverityBaselines.of(RiskEventType.SANCTION)))
                .confidence(new BigDecimal("0.950"))
                .countries(splitValues(record.get("countries")))
                .actors(actors)
                .hsCodes(List.of())
                .routes(List.of())
                .ports(List.of())
                .build();
    }

    /** OpenSanctions 用分号分隔多值（countries/program_ids/dataset） */
    static List<String> splitValues(String value) {
        String trimmed = Texts.trimToNull(value);
        if (trimmed == null) {
            return List.of();
        }
        return Arrays.stream(trimmed.split(";"))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    /** 摘要：命中数据集 + 制裁项目 + 制裁描述 */
    private static String buildSummary(String dataset, String programIds, String sanctions) {
        StringBuilder sb = new StringBuilder();
        if (dataset != null) {
            sb.append("数据集：").append(dataset).append("；");
        }
        if (programIds != null) {
            sb.append("项目：").append(programIds).append("；");
        }
        if (sanctions != null) {
            sb.append("制裁依据：").append(Texts.truncate(sanctions, 1000));
        }
        String summary = sb.toString().trim();
        return summary.isEmpty() ? null : summary;
    }
}
