package cn.greensmartplanet.gsc.risk.service.impl;

import cn.greensmartplanet.gsc.api.risk.dto.RiskIntelCountryRiskDTO;
import cn.greensmartplanet.gsc.api.risk.dto.RiskIntelEventBriefDTO;
import cn.greensmartplanet.gsc.api.risk.dto.RiskIntelOverviewDTO;
import cn.greensmartplanet.gsc.api.risk.dto.RiskIntelTypeCountDTO;
import cn.greensmartplanet.gsc.common.constant.SystemConstants;
import cn.greensmartplanet.gsc.risk.mapper.RiskIntelEventMapper;
import cn.greensmartplanet.gsc.risk.projection.CountryRiskRow;
import cn.greensmartplanet.gsc.risk.projection.LatestEventRow;
import cn.greensmartplanet.gsc.risk.service.RiskIntelOverviewService;
import cn.greensmartplanet.gsc.risk.support.CountryNormalizer;
import cn.greensmartplanet.gsc.risk.support.JsonValues;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 工作台地缘风险概览编排 —— KPI + 世界地图 + 类型分布 + 最新事件
 * <p>
 * 口径（与 {@code RiskIntelDigestServiceImpl} 一致）：只统计 status ∈ (RAW, NORMALIZED)，
 * 排除 MERGED（同一事件被多源重复报道后的归并行）与 DISCARDED（校验失败），
 * 否则地图与计数会被重复事件放大。
 * <p>
 * 归一化在这里做而不是在 SQL 里：{@code countries} 存的是各源的原始标签
 * （英文名/ISO2/ISO3/中文名混在一起），SQL 做不了归一，
 * 折中方案是 SQL 按原始标签聚合（几千行 → 约 150 个标签），Java 再合并成 ISO2。
 * 这样既不把全量事件拉进内存，也保持了归一逻辑的单点维护。
 *
 * @author gsc
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RiskIntelOverviewServiceImpl implements RiskIntelOverviewService {

    /** 高危阈值：与日报 HIGH 分级一致（规格 §10.3） */
    private static final int HIGH_THRESHOLD = 75;
    /** 默认地图窗口：24 小时 */
    private static final int DEFAULT_WINDOW_HOURS = 24;
    /** 允许的窗口取值（小时）：24h / 7d / 30d，其它值一律收敛到默认，防止前端传入超大窗口拖垮聚合 */
    private static final Set<Integer> ALLOWED_WINDOW_HOURS = Set.of(24, 168, 720);
    /** 默认最新事件条数 */
    private static final int DEFAULT_LATEST = 8;
    /** 最新事件条数上限 */
    private static final int MAX_LATEST = 50;

    private final RiskIntelEventMapper eventMapper;
    private final ObjectMapper objectMapper;
    /**
     * 概览缓存（Redis，多实例共享）。
     * <p>
     * 不用进程内 Map：多实例部署时各实例各存一份、过期时刻也不一致，
     * 同一次轮询可能返回不同数字（CLAUDE.md §7.2.2）。
     */
    private final RedisTemplate<String, Object> redisTemplate;

    /**
     * 工作台概览
     *
     * @param hours 地图/类型分布/最新事件的窗口（小时）：24 / 168 / 720，非法值按 24 处理
     * @param top   最新事件条数，收敛到 [1, 50]，未传按 8
     */
    @Override
    public RiskIntelOverviewDTO overview(int hours, int top) {
        int windowHours = normalizeWindowHours(hours);
        int latestLimit = normalizeTop(top);

        // 0. 先看缓存：这份数据不含租户维度（所有用户看到的一样），采集源最快 15 分钟才更新，
        //    不缓存的话每个用户每 60 秒都会把 6 条聚合查询重算一遍。
        String cacheKey = SystemConstants.RISK_INTEL_OVERVIEW_CACHE_PREFIX + windowHours + ":" + latestLimit;
        RiskIntelOverviewDTO cached = readCache(cacheKey);
        if (cached != null) {
            return cached;
        }

        // 1. 缓存未命中 → 回源数据库
        RiskIntelOverviewDTO overview = loadOverview(windowHours, latestLimit);
        // 2. 写回缓存（失败只记日志，不影响本次返回）
        writeCache(cacheKey, overview);
        return overview;
    }

    /**
     * 回源计算工作台概览（KPI + 地图 + 类型分布 + 最新事件）
     *
     * @param windowHours 已收敛过的窗口小时
     * @param latestLimit 已收敛过的事件条数
     */
    private RiskIntelOverviewDTO loadOverview(int windowHours, int latestLimit) {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime since = now.minusHours(windowHours);

        // 1. KPI：近 24h 高危固定按 24 小时算（卡片标题写的就是「近24h高危事件」），
        //    不随地图窗口变化；今日新增固定按自然日 0 点起算
        int highSeverity24h = eventMapper.countHighSeveritySince(now.minusHours(DEFAULT_WINDOW_HOURS), HIGH_THRESHOLD);
        int todayNew = eventMapper.countSince(LocalDate.now().atStartOfDay());
        int sourceCount = eventMapper.countDistinctSourceSince(since);

        // 2. 地图：SQL 按原始标签聚合，这里归一并合并同一国家的多个标签
        List<RiskIntelCountryRiskDTO> countries = mergeCountries(
                eventMapper.selectCountryRisk(since, HIGH_THRESHOLD));

        // 3. 类型分布：SQL 已按数量倒序
        List<RiskIntelTypeCountDTO> types = eventMapper.countByTypeSince(since).stream()
                .map(row -> new RiskIntelTypeCountDTO(row.getEventType(), nvl(row.getEventCount())))
                .toList();

        // 4. 最新事件：与地图/类型分布同一个窗口（否则空态文案「当前窗口内暂无事件」与数据对不上）
        List<RiskIntelEventBriefDTO> latest = eventMapper.selectLatestBrief(since, latestLimit).stream()
                .map(this::toBrief)
                .toList();

        return RiskIntelOverviewDTO.builder()
                .highSeverity24h(highSeverity24h)
                .todayNew(todayNew)
                .countryCount(countries.size())
                .sourceCount(sourceCount)
                .countries(countries)
                .types(types)
                .latest(latest)
                .build();
    }

    /**
     * 读缓存；未命中、类型不符或 Redis 故障都返回 null 交给回源逻辑处理
     * <p>
     * 缓存读取失败绝不阻断业务：这份数据本来就是可以重算的展示数据，
     * Redis 抖动时宁可慢一点回源，也不能让工作台整个打不开。
     */
    private RiskIntelOverviewDTO readCache(String key) {
        try {
            Object cached = redisTemplate.opsForValue().get(key);
            if (cached instanceof RiskIntelOverviewDTO hit) {
                return hit;
            }
            // Jackson 默认类型信息缺失时可能反序列化成 Map，统一转回目标类型
            return cached == null ? null : objectMapper.convertValue(cached, RiskIntelOverviewDTO.class);
        } catch (Exception e) {
            log.warn("[工作台概览] 缓存读取失败，改为回源: key={}, error={}", key, e.getMessage());
            return null;
        }
    }

    /** 写缓存；失败只记日志，不影响本次已经算好的结果 */
    private void writeCache(String key, RiskIntelOverviewDTO value) {
        try {
            redisTemplate.opsForValue().set(key, value,
                    Duration.ofSeconds(SystemConstants.RISK_INTEL_OVERVIEW_CACHE_TTL));
        } catch (Exception e) {
            log.warn("[工作台概览] 缓存写入失败（不影响本次返回）: key={}, error={}", key, e.getMessage());
        }
    }

    /**
     * 原始标签聚合结果 → 按 ISO2 合并的国家风险列表
     * <p>
     * 同一国家可能同时以 {@code "China"} / {@code "CN"} / {@code "中国"} 三种标签出现，
     * 这里累加计数、取最高严重度；无法识别的标签直接丢弃（不上地图，不影响其它国家）。
     *
     * @param rows SQL 按原始标签聚合的结果
     * @return 按最高严重度倒序（同分按事件数倒序）的国家列表
     */
    private List<RiskIntelCountryRiskDTO> mergeCountries(List<CountryRiskRow> rows) {
        Map<String, RiskIntelCountryRiskDTO> merged = new HashMap<>();
        for (CountryRiskRow row : rows) {
            // 一个原始标签可能含多个国家（GDACS 会给 "South Sudan, Central African Republic"），
            // 用 toIso2List 拆开，每个国家各记一次该事件的计数
            List<String> iso2Codes = CountryNormalizer.toIso2List(row.getRawCountry());
            if (iso2Codes.isEmpty()) {
                // 识别不了的国家标签（自由文本国籍、拼写变体）不上地图：丢弃比画错位置好
                log.debug("[工作台概览] 无法识别的国家标签，已跳过：{}", row.getRawCountry());
                continue;
            }
            for (String iso2 : iso2Codes) {
                RiskIntelCountryRiskDTO accumulator = merged.computeIfAbsent(iso2,
                        code -> RiskIntelCountryRiskDTO.builder()
                                .countryCode(code)
                                .nameZh(CountryNormalizer.displayName(code))
                                .build());
                accumulator.setEventCount(accumulator.getEventCount() + nvl(row.getEventCount()));
                accumulator.setHighCount(accumulator.getHighCount() + nvl(row.getHighCount()));
                accumulator.setMaxSeverity(Math.max(accumulator.getMaxSeverity(), nvl(row.getMaxSeverity())));
            }
        }
        // 排序：色阶用最高严重度，所以按它倒序；同严重度时事件多的排前面
        return merged.values().stream()
                .sorted(Comparator.comparingInt(RiskIntelCountryRiskDTO::getMaxSeverity).reversed()
                        .thenComparing(Comparator.comparingInt(RiskIntelCountryRiskDTO::getEventCount).reversed())
                        .thenComparing(RiskIntelCountryRiskDTO::getCountryCode))
                .toList();
    }

    /** 事件投影 → 事件流 DTO（雪花 ID 转字符串，国家标签转中文名） */
    private RiskIntelEventBriefDTO toBrief(LatestEventRow row) {
        return RiskIntelEventBriefDTO.builder()
                .id(row.getId() == null ? null : String.valueOf(row.getId()))
                .title(row.getTitle())
                .eventType(row.getEventType())
                .severity(nvl(row.getSeverity()))
                .countryNameZh(firstCountryName(row.getCountries()))
                .publishedAt(row.getPublishedAt())
                .url(row.getUrl())
                .build();
    }

    /**
     * countries JSON 数组 → 首个可识别国家的中文名
     *
     * @return 中文名；数组为空或全部无法识别时返回 null（前端不渲染国家标签）
     */
    private String firstCountryName(String countriesJson) {
        for (String raw : JsonValues.readArray(objectMapper, countriesJson)) {
            List<String> iso2Codes = CountryNormalizer.toIso2List(raw);
            if (!iso2Codes.isEmpty()) {
                return CountryNormalizer.displayName(iso2Codes.get(0));
            }
        }
        return null;
    }

    /** 窗口收敛：只接受 24/168/720，其它一律按默认 24 小时（防止超大窗口拖垮聚合） */
    private static int normalizeWindowHours(int hours) {
        return ALLOWED_WINDOW_HOURS.contains(hours) ? hours : DEFAULT_WINDOW_HOURS;
    }

    /** 条数收敛：未传按默认 8，上限 50 */
    private static int normalizeTop(int top) {
        if (top <= 0) {
            return DEFAULT_LATEST;
        }
        return Math.min(top, MAX_LATEST);
    }

    /** Integer 计数 → int，null 视为 0 */
    private static int nvl(Integer value) {
        return value == null ? 0 : value;
    }
}
