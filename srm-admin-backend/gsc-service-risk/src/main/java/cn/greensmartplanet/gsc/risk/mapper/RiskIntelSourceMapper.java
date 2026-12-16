package cn.greensmartplanet.gsc.risk.mapper;

import cn.greensmartplanet.gsc.risk.entity.RiskIntelSource;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;

/**
 * 地缘情报数据源 Mapper
 *
 * @author gsc
 */
public interface RiskIntelSourceMapper extends BaseMapper<RiskIntelSource> {

    /**
     * 按源编码查启用的源（采集入口：每轮开始前定位 source_id）
     * <p>等价 SQL：{@code SELECT ... FROM risk_intel_source WHERE source_code = ? AND is_deleted = 0 LIMIT 1}
     */
    RiskIntelSource selectByCode(@Param("sourceCode") String sourceCode);

    /**
     * 采集成功回写：游标 + 采集时间 + 成功时间，success_count + 1
     * <p>等价 SQL：{@code UPDATE risk_intel_source SET last_cursor=?, last_fetched_at=?, last_success_at=?,
     * last_status='SUCCESS', last_error=NULL, success_count=success_count+1 WHERE id=?}
     */
    int markSuccess(@Param("id") Long id,
                    @Param("cursor") String cursor,
                    @Param("fetchedAt") LocalDateTime fetchedAt);

    /**
     * 采集失败回写：只记状态与原因（截断 500 字符），failure_count + 1
     * <p>等价 SQL：{@code UPDATE risk_intel_source SET last_fetched_at=?, last_status='FAILED',
     * last_error=?, failure_count=failure_count+1 WHERE id=?}
     */
    int markFailure(@Param("id") Long id,
                    @Param("error") String error,
                    @Param("fetchedAt") LocalDateTime fetchedAt);
}
