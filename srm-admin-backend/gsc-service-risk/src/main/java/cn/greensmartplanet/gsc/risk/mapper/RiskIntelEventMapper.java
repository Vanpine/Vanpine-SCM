package cn.greensmartplanet.gsc.risk.mapper;

import cn.greensmartplanet.gsc.risk.entity.RiskIntelEvent;
import cn.greensmartplanet.gsc.risk.projection.CountryRiskRow;
import cn.greensmartplanet.gsc.risk.projection.LatestEventRow;
import cn.greensmartplanet.gsc.risk.projection.RiskIntelEventRow;
import cn.greensmartplanet.gsc.risk.projection.SourceCountRow;
import cn.greensmartplanet.gsc.risk.projection.TypeCountRow;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 地缘风险事件 Mapper
 *
 * @author gsc
 */
public interface RiskIntelEventMapper extends BaseMapper<RiskIntelEvent> {

    /**
     * 批量幂等插入：{@code INSERT IGNORE} + 唯一键 uk_source_external(source_id, external_id)
     * <p>
     * 并发/重放场景下由数据库唯一键兜底（CLAUDE.md §7.2.3），返回实际插入行数；
     * 被唯一键挡掉的重复记录计入「已存在」，不报错、不覆盖已有事件。
     *
     * @param list 同一来源的一批事件（调用方按 500 条分片）
     * @return 实际插入行数
     */
    int insertIgnoreBatch(@Param("list") List<RiskIntelEvent> list);

    /**
     * 取去重窗口内的候选事件（SimHash 相似度比较用）
     * <p>等价 SQL：{@code SELECT id, source_id, dedup_hash, ... FROM risk_intel_event
     * WHERE fetched_at >= ? AND status IN ('RAW','NORMALIZED') AND is_deleted = 0
     * AND source_id <> ? ORDER BY id DESC LIMIT ?}
     * <p>⚠️ 必须排除当前源：相似合并只处理「跨源的同一件事」，同源重复已由 external_id 幂等挡掉。
     *
     * @param since    窗口起点
     * @param sourceId 当前采集源 ID（其结果不参与本轮比较）
     * @param limit    候选上限
     */
    List<RiskIntelEvent> selectRecentForDedup(@Param("since") LocalDateTime since,
                                              @Param("sourceId") Long sourceId,
                                              @Param("limit") int limit);

    /**
     * 取某自然日的事件（日报统计口径：以发布时间为准，缺失时退回采集时间）
     * <p>等价 SQL：{@code SELECT ... FROM risk_intel_event
     * WHERE COALESCE(published_at, fetched_at) >= ? AND COALESCE(published_at, fetched_at) < ?
     * AND status IN ('RAW','NORMALIZED') AND is_deleted = 0 ORDER BY severity DESC, published_at DESC LIMIT ?}
     */
    List<RiskIntelEvent> selectForDigest(@Param("from") LocalDateTime from,
                                         @Param("to") LocalDateTime to,
                                         @Param("limit") int limit);

    /**
     * 超管列表页分页查询：联表 risk_intel_source 带出来源编码与名称
     * <p>
     * 只返回「有效事件」（status ∈ RAW / NORMALIZED），与日报统计口径一致：MERGED 是同一事件
     * 被其他源重复报道后的归并行，DISCARDED 是校验失败被丢弃的行，两者出现在列表里会让用户
     * 误以为同一件事发生了多次。需要排查合并情况时应直接查库，不走该接口。
     * <p>
     * 分页用 LIMIT/OFFSET 而非 MP 分页插件：该查询需联表，已手写 XML（CLAUDE.md §5.1）。
     *
     * @param eventType      事件类型过滤，null/空 表示不过滤
     * @param minSeverity    最低严重度过滤，null 表示不过滤
     * @param keyword        标题/摘要模糊匹配，null/空 表示不过滤
     * @param countryAliases 国家原始写法集合（由 ISO2 归一得到），空集合表示不过滤
     * @param sourceCode     数据源编码过滤（risk_intel_source.source_code），null/空 表示不过滤
     * @param offset         偏移量（由 Service 校验后计算，不为负）
     * @param limit          每页条数（由 Service 校验后传入）
     */
    List<RiskIntelEventRow> selectPageForAdmin(@Param("eventType") String eventType,
                                               @Param("minSeverity") Integer minSeverity,
                                               @Param("keyword") String keyword,
                                               @Param("countryAliases") List<String> countryAliases,
                                               @Param("sourceCode") String sourceCode,
                                               @Param("offset") int offset,
                                               @Param("limit") int limit);

    /**
     * 列表页总数（与 {@link #selectPageForAdmin} 条件完全一致，否则分页器页码会错）
     */
    long countForAdmin(@Param("eventType") String eventType,
                       @Param("minSeverity") Integer minSeverity,
                       @Param("keyword") String keyword,
                       @Param("countryAliases") List<String> countryAliases,
                       @Param("sourceCode") String sourceCode);

    /**
     * 数据源选项：各情报源及其库内可用事件数
     * <p>
     * 供列表页「数据源」下拉。无数据的源（采集失败或尚未产出）也会返回，eventCount = 0。
     */
    List<SourceCountRow> selectSourceCounts();

    // ==================== 工作台概览（地缘风险指挥中心） ====================

    /**
     * 按国家聚合风险 —— 用 JSON_TABLE 把 countries 数组展开后按原始标签分组
     * <p>
     * 返回的是**未归一化的原始标签**（英文名/ISO2/ISO3/中文名混在一起），由
     * {@code RiskIntelOverviewService} 经 {@code CountryNormalizer} 合并成 ISO2。
     * SQL 只负责把几千行事件压成「约 150 个原始标签」的量级，归一留在 Java 单点维护。
     * <p>
     * 口径与日报一致：只统计 status ∈ (RAW, NORMALIZED)，排除 MERGED（重复事件）与
     * DISCARDED（非法），否则地图会被同一事件的多源重复刷成深红。
     * <p>
     * 索引：{@code idx_published_at} 做窗口范围扫描。
     *
     * @param since         统计窗口起点
     * @param highThreshold 高危阈值（severity >= 该值计入 highCount）
     */
    List<CountryRiskRow> selectCountryRisk(@Param("since") LocalDateTime since,
                                            @Param("highThreshold") int highThreshold);

    /**
     * 按事件类型统计窗口内事件数，按数量倒序
     */
    List<TypeCountRow> countByTypeSince(@Param("since") LocalDateTime since);

    /**
     * 工作台事件流：窗口内最新的事件（按发布时间倒序）
     * <p>索引：{@code idx_published_at} 反向扫描，无 filesort。
     *
     * @param since 窗口起点（与地图/类型分布同一个窗口，否则「当前窗口内暂无事件」的空态文案与数据对不上）
     * @param limit 最多返回条数
     */
    List<LatestEventRow> selectLatestBrief(@Param("since") LocalDateTime since,
                                           @Param("limit") int limit);

    /**
     * 近 N 小时的高危事件数（工作台 KPI，固定 24h，不随地图窗口变化）
     */
    int countHighSeveritySince(@Param("since") LocalDateTime since,
                               @Param("minSeverity") int minSeverity);

    /**
     * 自某时刻起的事件数（工作台 KPI「今日新增」）
     */
    int countSince(@Param("since") LocalDateTime since);

    /**
     * 窗口内有产出的数据源数（工作台 KPI「数据源覆盖」）
     */
    int countDistinctSourceSince(@Param("since") LocalDateTime since);
}
