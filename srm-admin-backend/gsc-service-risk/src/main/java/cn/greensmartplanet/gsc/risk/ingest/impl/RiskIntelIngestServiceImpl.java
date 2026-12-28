package cn.greensmartplanet.gsc.risk.ingest.impl;

import cn.greensmartplanet.gsc.risk.collector.CollectedEvent;
import cn.greensmartplanet.gsc.risk.config.RiskIntelProperties;
import cn.greensmartplanet.gsc.risk.entity.RiskIntelEvent;
import cn.greensmartplanet.gsc.risk.entity.RiskIntelSource;
import cn.greensmartplanet.gsc.risk.enums.RiskEventStatus;
import cn.greensmartplanet.gsc.risk.enums.RiskEventType;
import cn.greensmartplanet.gsc.risk.enums.RiskSourceType;
import cn.greensmartplanet.gsc.risk.ingest.IngestSummary;
import cn.greensmartplanet.gsc.risk.ingest.RiskIntelIngestService;
import cn.greensmartplanet.gsc.risk.mapper.RiskIntelEventMapper;
import cn.greensmartplanet.gsc.risk.support.CountryNormalizer;
import cn.greensmartplanet.gsc.risk.support.ExternalIds;
import cn.greensmartplanet.gsc.risk.support.JsonValues;
import cn.greensmartplanet.gsc.risk.support.SimHash;
import cn.greensmartplanet.gsc.risk.support.SimilarHashIndex;
import cn.greensmartplanet.gsc.risk.support.Texts;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 事件入库实现
 * <p>
 * 两层去重（规格 §9.2 + §14）：
 * <ol>
 *   <li><b>幂等</b>：{@code uk_source_external(source_id, external_id)} + {@code INSERT IGNORE}，
 *       采集重放、多实例并发都只落一行；</li>
 *   <li><b>相似合并</b>：SimHash 64 位指纹，与 24 小时窗口内主事件比较，
 *       汉明距离 ≤ 阈值（默认 5 ≈ 相似度 0.92）判为同一事件，写成 status=MERGED 并指向主事件。
 *       保留这行而不是直接丢弃，是为了 Phase 1 的「多源印证」升级系数（规格 §10.2）。</li>
 * </ol>
 * 事务：整轮一个事务，任一批写入失败则整轮回滚，避免半轮数据造成「部分入库 + 游标已推进」的不一致。
 *
 * @author gsc
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RiskIntelIngestServiceImpl implements RiskIntelIngestService {

    /** 单批写入条数（控制单条 SQL 体积） */
    private static final int BATCH_SIZE = 500;
    /** 列宽限制（与 DDL 保持一致，超出截断而不是让整批失败） */
    private static final int TITLE_MAX = 512;
    private static final int URL_MAX = 1024;
    private static final int EXTERNAL_ID_MAX = 255;
    /** 平台级公共事件 */
    private static final long PLATFORM_TENANT_ID = 0L;

    private final RiskIntelEventMapper eventMapper;
    private final RiskIntelProperties properties;
    private final ObjectMapper objectMapper;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public IngestSummary ingest(RiskIntelSource source, List<CollectedEvent> events) {
        if (events == null || events.isEmpty()) {
            return IngestSummary.empty();
        }
        LocalDateTime fetchedAt = LocalDateTime.now();

        // 1. 字段校验 + 实体转换 + 指纹计算
        List<RiskIntelEvent> drafts = new ArrayList<>(events.size());
        int invalid = 0;
        for (CollectedEvent collected : events) {
            RiskIntelEvent event = toEntity(source, collected, fetchedAt);
            if (event == null) {
                invalid++;
                continue;
            }
            drafts.add(event);
        }
        if (drafts.isEmpty()) {
            return new IngestSummary(events.size(), invalid, 0, 0, 0);
        }

        // 2. 取 24 小时窗口内的**其它源**事件建索引（一次查询，避免逐条查库）
        //    相似合并只处理「同一件事被不同源重复报道」，所以候选集排除当前源：
        //    同源内的真重复已由唯一键 uk_source_external 幂等挡掉，把同源条目也放进比较，
        //    会把措辞相似但彼此无关的条目错误归并 —— 实测 Federal Register 101 条里 82 条被误合并
        //    （「NYSE National / NYSE Arca / Nasdaq PHLX」是不同交易所的不同文件，
        //    只因「Self-Regulatory Organizations; …; Notice of Filing」这段样板前缀相似）。
        //    制裁名单类源（source_type=SANCTION）依旧整体跳过：名单条目是「已核实的登记项」，
        //    按名称相似合并会把两条不同的被制裁主体并成一条。
        boolean mergeSimilar = !RiskSourceType.SANCTION.name().equals(source.getSourceType());
        int windowHours = Math.max(properties.getDedup().getWindowHours(), 1);
        int candidateLimit = Math.max(properties.getDedup().getCandidateLimit(), 1);
        List<RiskIntelEvent> recent = mergeSimilar
                ? eventMapper.selectRecentForDedup(fetchedAt.minusHours(windowHours), source.getId(), candidateLimit)
                : List.of();
        SimilarHashIndex index = new SimilarHashIndex(properties.getDedup().getSimhashHammingDistance());
        for (RiskIntelEvent event : recent) {
            Long hash = SimHash.fromHex(event.getDedupHash());
            if (hash != null) {
                index.add(event.getId(), hash);
            }
        }

        // 3. 逐条判重：命中**其它源**的主事件 → MERGED；未命中直接作为新事件落库。
        //    本轮草稿不写回索引：它们与当前源同源，按上面的规则本就不该互相比较。
        int merged = 0;
        for (RiskIntelEvent draft : drafts) {
            long hash = parseHash(draft.getDedupHash());
            if (hash == 0L || !mergeSimilar) {
                continue;
            }
            Long primary = index.findSimilar(hash);
            if (primary != null) {
                draft.setStatus(RiskEventStatus.MERGED.name());
                draft.setMergedIntoId(primary);
                merged++;
            }
        }

        // 4. 分批 INSERT IGNORE；affected rows 即真实新增数，差额是幂等命中的重复
        int inserted = 0;
        for (int from = 0; from < drafts.size(); from += BATCH_SIZE) {
            List<RiskIntelEvent> chunk = drafts.subList(from, Math.min(from + BATCH_SIZE, drafts.size()));
            inserted += eventMapper.insertIgnoreBatch(chunk);
        }
        int duplicate = drafts.size() - inserted;

        log.info("[风险入库][{}] {}（窗口候选 {} 条）", source.getSourceCode(),
                new IngestSummary(events.size(), invalid, inserted, duplicate, merged).describe(),
                index.size());
        return new IngestSummary(events.size(), invalid, inserted, duplicate, merged);
    }

    /**
     * 事件草稿 → 实体。
     *
     * @return null 表示字段非法（缺 external_id / 缺原文链接 / 缺标题），计入 invalid
     */
    private RiskIntelEvent toEntity(RiskIntelSource source, CollectedEvent collected, LocalDateTime fetchedAt) {
        // 1. 必填校验：规格 §14 要求所有事件带原文链接；external_id 是幂等键
        if (collected == null || !Texts.isHttpUrl(collected.getUrl())
                || Texts.trimToNull(collected.getExternalId()) == null
                || Texts.trimToNull(collected.getTitle()) == null) {
            return null;
        }

        // 2. 指纹：标题 + 摘要（字符二元组特征让中文标题也能稳定出指纹）
        String fingerprintText = collected.getSummary() == null
                ? collected.getTitle()
                : collected.getTitle() + " " + collected.getSummary();
        long hash = SimHash.fingerprint(fingerprintText);

        // 3. 限长（DDL 列宽）与默认值
        String summary = Texts.truncate(collected.getSummary(), 4000);
        String evidenceQuote = Texts.truncate(collected.getEvidenceQuote(), 4000);
        RiskEventType eventType = collected.getEventType() == null ? RiskEventType.OTHER : collected.getEventType();

        return RiskIntelEvent.builder()
                .id(IdWorker.getId())
                .tenantId(PLATFORM_TENANT_ID)
                .sourceId(source.getId())
                .externalId(ExternalIds.stable(collected.getExternalId()))
                .dedupHash(SimHash.toHex(hash))
                .title(Texts.truncate(collected.getTitle(), TITLE_MAX))
                .summary(summary)
                .url(Texts.truncate(collected.getUrl(), URL_MAX))
                .evidenceQuote(evidenceQuote)
                // 源未给发布时间时回填采集时间，保证日报按日归档不漏事件
                .publishedAt(collected.getPublishedAt() == null ? fetchedAt : collected.getPublishedAt())
                .fetchedAt(fetchedAt)
                .eventType(eventType.name())
                .severity(clampSeverity(collected.getSeverity()))
                .confidence(clampConfidence(collected.getConfidence()))
                // 同一国家的多个写法（"US" + "United States"）只留一个：
                // 否则地图统计按原始标签分组时会把同一个事件计两次
                .countries(JsonValues.toArray(objectMapper, CountryNormalizer.dedupeByCountry(collected.getCountries())))
                .actors(JsonValues.toArray(objectMapper, collected.getActors()))
                .hsCodes(JsonValues.toArray(objectMapper, collected.getHsCodes()))
                .routes(JsonValues.toArray(objectMapper, collected.getRoutes()))
                .ports(JsonValues.toArray(objectMapper, collected.getPorts()))
                .status(RiskEventStatus.RAW.name())
                .mergedIntoId(null)
                .build();
    }

    /** 严重度收敛到 0-100 */
    private static int clampSeverity(int severity) {
        return Math.max(0, Math.min(100, severity));
    }

    /** 十六进制指纹 → 64 位；非法或空指纹返回 0（0 不参与相似比较） */
    private static long parseHash(String hex) {
        Long parsed = SimHash.fromHex(hex);
        return parsed == null ? 0L : parsed;
    }

    /** 置信度收敛到 0-1（保留 3 位小数，与 DECIMAL(4,3) 对齐） */
    private static BigDecimal clampConfidence(BigDecimal confidence) {
        if (confidence == null) {
            return BigDecimal.ZERO;
        }
        BigDecimal clamped = confidence.max(BigDecimal.ZERO).min(BigDecimal.ONE);
        return clamped.setScale(3, java.math.RoundingMode.HALF_UP);
    }
}
