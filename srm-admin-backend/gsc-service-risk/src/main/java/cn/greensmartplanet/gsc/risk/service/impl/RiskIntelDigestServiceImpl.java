package cn.greensmartplanet.gsc.risk.service.impl;

import cn.greensmartplanet.gsc.risk.config.RiskIntelProperties;
import cn.greensmartplanet.gsc.risk.service.RiskIntelDigestService;
import cn.greensmartplanet.gsc.risk.entity.RiskIntelDigest;
import cn.greensmartplanet.gsc.risk.entity.RiskIntelEvent;
import cn.greensmartplanet.gsc.risk.mapper.RiskIntelDigestMapper;
import cn.greensmartplanet.gsc.risk.mapper.RiskIntelEventMapper;
import cn.greensmartplanet.gsc.risk.support.JsonValues;
import cn.greensmartplanet.gsc.risk.support.Texts;
import cn.greensmartplanet.gsc.risk.vo.RiskIntelDigestVO;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 每日汇总实现
 * <p>
 * 口径（与规格 §10.3 分级一致）：只统计 status ∈ {RAW, NORMALIZED} 的事件，
 * MERGED（24 小时内相似重复）与 DISCARDED 不计入，避免同一事件被多个源重复计数；
 * 按发布时间归日，源未给发布时间时用采集时间（入库时已回填）。
 * <p>
 * 幂等：risk_intel_digest 唯一键 (tenant_id, digest_date) + ON DUPLICATE KEY UPDATE，
 * 重跑同一天只会覆盖统计结果，不会产生第二行（规格 §11.4 只取最新一份）。
 *
 * @author gsc
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RiskIntelDigestServiceImpl implements RiskIntelDigestService {

    /** 平台级全局日报（租户级日报在订阅/暴露映射上线后再按 tenant_id 细分） */
    private static final long PLATFORM_TENANT_ID = 0L;
    /** HIGH 阈值（规格 §10.3） */
    private static final int HIGH_THRESHOLD = 75;
    /** MEDIUM 阈值（规格 §10.3） */
    private static final int MEDIUM_THRESHOLD = 50;
    /** 摘要里最多列出的类型/国家数 */
    private static final int TOP_LABELS = 5;
    /** 摘要里重点事件标题的截断长度 */
    private static final int TITLE_IN_SUMMARY_MAX = 80;

    private final RiskIntelEventMapper eventMapper;
    private final RiskIntelDigestMapper digestMapper;
    private final RiskIntelProperties properties;
    private final ObjectMapper objectMapper;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public RiskIntelDigest generateDaily(LocalDate date) {
        LocalDateTime from = date.atStartOfDay();
        LocalDateTime to = date.plusDays(1).atStartOfDay();
        int limit = Math.max(properties.getDigest().getWindowLimit(), 1);

        // 1. 取当天事件（SQL 已按严重度倒序，直接截断即重点事件）
        List<RiskIntelEvent> events = eventMapper.selectForDigest(from, to, limit);
        if (events.size() >= limit) {
            // 不静默截断：统计口径会偏小，明确告警提示调大 window-limit
            log.warn("[日报][{}] 事件数达到上限 {}，汇总统计不完整，请调大 gsc.risk-intel.digest.window-limit",
                    date, limit);
        }

        // 2. 分级计数 + 数据源覆盖
        int high = 0;
        int medium = 0;
        int low = 0;
        Set<Long> sourceIds = new HashSet<>();
        for (RiskIntelEvent event : events) {
            int severity = event.getSeverity() == null ? 0 : event.getSeverity();
            if (severity >= HIGH_THRESHOLD) {
                high++;
            } else if (severity >= MEDIUM_THRESHOLD) {
                medium++;
            } else {
                low++;
            }
            if (event.getSourceId() != null) {
                sourceIds.add(event.getSourceId());
            }
        }

        // 3. 类型分布与国家分布（国家取 countries JSON 数组，去重计数）
        Map<String, Integer> typeCounts = countByEventType(events);
        Map<String, Integer> countryCounts = countByCountry(events);

        // 4. 重点事件（最多 top-events 条，含原文链接）
        String topEvents = buildTopEvents(events);

        // 5. 中文摘要（页面/助手可直接展示，不只是一个分数）
        String summary = buildSummary(date, events.size(), high, medium, low,
                sourceIds.size(), typeCounts, countryCounts, events);

        RiskIntelDigest digest = RiskIntelDigest.builder()
                .id(IdWorker.getId())
                .tenantId(PLATFORM_TENANT_ID)
                .digestDate(date)
                .totalEvents(events.size())
                .highCount(high)
                .mediumCount(medium)
                .lowCount(low)
                .sourceCount(sourceIds.size())
                .typeCounts(JsonValues.toObject(objectMapper, typeCounts))
                .countryCounts(JsonValues.toObject(objectMapper, countryCounts))
                .topEvents(topEvents)
                .summary(summary)
                .generatedAt(LocalDateTime.now())
                .build();

        // 6. 幂等落库：同日重跑覆盖统计结果
        digestMapper.upsert(digest);
        log.info("[日报][{}] 生成完成：事件 {} 条（HIGH {} / MEDIUM {} / LOW {}），数据源 {} 个",
                date, events.size(), high, medium, low, sourceIds.size());
        return digest;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public RiskIntelDigestVO generateDigest(LocalDate date) {
        // 未传日期默认昨天，与每日 08:30 定时任务口径一致
        LocalDate target = date == null ? LocalDate.now().minusDays(1) : date;
        return RiskIntelDigestVO.from(generateDaily(target));
    }

    /** 按事件类型计数，按数量倒序 */
    private Map<String, Integer> countByEventType(List<RiskIntelEvent> events) {
        Map<String, Integer> counts = new HashMap<>();
        for (RiskIntelEvent event : events) {
            String type = event.getEventType() == null ? "OTHER" : event.getEventType();
            counts.merge(type, 1, Integer::sum);
        }
        return sortByCountDesc(counts);
    }

    /** 按国家计数（事件可涉及多个国家，各计一次） */
    private Map<String, Integer> countByCountry(List<RiskIntelEvent> events) {
        Map<String, Integer> counts = new HashMap<>();
        for (RiskIntelEvent event : events) {
            // countries 是 JSON 数组文本，这里逐条解析；数量级在千级，开销可接受
            for (String country : JsonValues.readArray(objectMapper, event.getCountries())) {
                if (Texts.trimToNull(country) != null) {
                    counts.merge(country.trim(), 1, Integer::sum);
                }
            }
        }
        return sortByCountDesc(counts);
    }

    /** 计数 Map 按数量倒序（同数量按 key 字典序，保证重跑结果稳定） */
    private static Map<String, Integer> sortByCountDesc(Map<String, Integer> counts) {
        List<Map.Entry<String, Integer>> entries = new ArrayList<>(counts.entrySet());
        entries.sort(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder())
                .thenComparing(Map.Entry.comparingByKey()));
        Map<String, Integer> sorted = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> entry : entries) {
            sorted.put(entry.getKey(), entry.getValue());
        }
        return sorted;
    }

    /** 重点事件 JSON：id/标题/类型/严重度/原文链接/发布时间/置信度（严禁只给分数，规格 §12） */
    private String buildTopEvents(List<RiskIntelEvent> events) {
        int top = Math.max(properties.getDigest().getTopEvents(), 0);
        if (top == 0 || events.isEmpty()) {
            return null;
        }
        List<Map<String, Object>> rows = new ArrayList<>(top);
        for (RiskIntelEvent event : events.subList(0, Math.min(top, events.size()))) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", event.getId() == null ? null : String.valueOf(event.getId()));
            row.put("title", event.getTitle());
            row.put("eventType", event.getEventType());
            row.put("severity", event.getSeverity());
            row.put("confidence", event.getConfidence());
            row.put("url", event.getUrl());
            row.put("publishedAt", event.getPublishedAt() == null ? null : event.getPublishedAt().toString());
            rows.add(row);
        }
        return JsonValues.toJson(objectMapper, rows);
    }

    /** 中文摘要：数量、分级、源覆盖、主要类型/国家、重点事件标题 */
    private String buildSummary(LocalDate date, int total, int high, int medium, int low, int sourceCount,
                                Map<String, Integer> typeCounts, Map<String, Integer> countryCounts,
                                List<RiskIntelEvent> events) {
        StringBuilder sb = new StringBuilder();
        sb.append(date).append(" 共采集 ").append(total).append(" 条地缘风险事件（HIGH ")
                .append(high).append(" / MEDIUM ").append(medium).append(" / LOW ").append(low)
                .append("），覆盖 ").append(sourceCount).append(" 个数据源。");

        String typeText = topLabels(typeCounts);
        if (!typeText.isEmpty()) {
            sb.append("主要类型：").append(typeText).append("。");
        }
        String countryText = topLabels(countryCounts);
        if (!countryText.isEmpty()) {
            sb.append("国家/地区集中：").append(countryText).append("。");
        }

        // 重点事件：取前 3 条标题，给出可追溯的线索（完整列表在 top_events JSON 里）
        List<String> titles = new ArrayList<>();
        for (RiskIntelEvent event : events) {
            if (titles.size() >= 3) {
                break;
            }
            String title = Texts.truncate(event.getTitle(), TITLE_IN_SUMMARY_MAX);
            if (title != null) {
                titles.add(title);
            }
        }
        if (!titles.isEmpty()) {
            sb.append("重点事件：").append(String.join("；", titles)).append("。");
        }
        return sb.toString();
    }

    /** 取计数前 N 的标签，拼成 "POLICY 20、SANCTION 10" */
    private static String topLabels(Map<String, Integer> counts) {
        List<String> labels = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            if (labels.size() >= TOP_LABELS) {
                break;
            }
            labels.add(entry.getKey() + " " + entry.getValue());
        }
        return String.join("、", labels);
    }
}
