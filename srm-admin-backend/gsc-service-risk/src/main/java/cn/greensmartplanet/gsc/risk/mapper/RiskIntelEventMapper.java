package cn.greensmartplanet.gsc.risk.mapper;

import cn.greensmartplanet.gsc.risk.entity.RiskIntelEvent;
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
     * 取去重窗口内的主事件（SimHash 相似度比较的候选集）
     * <p>等价 SQL：{@code SELECT id, source_id, dedup_hash, event_type, published_at FROM risk_intel_event
     * WHERE fetched_at >= ? AND status IN ('RAW','NORMALIZED') AND is_deleted = 0 ORDER BY id DESC LIMIT ?}
     */
    List<RiskIntelEvent> selectRecentForDedup(@Param("since") LocalDateTime since,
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
}
