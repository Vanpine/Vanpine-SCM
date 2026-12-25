package cn.greensmartplanet.gsc.risk.mapper;

import cn.greensmartplanet.gsc.risk.entity.RiskIntelDigest;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;

/**
 * 每日汇总 Mapper
 *
 * @author gsc
 */
public interface RiskIntelDigestMapper extends BaseMapper<RiskIntelDigest> {

    /**
     * 按（tenant_id, digest_date）幂等写入：存在则整行覆盖统计结果
     * <p>等价 SQL：{@code INSERT INTO risk_intel_digest (...) VALUES (...) ON DUPLICATE KEY UPDATE ...}
     * <p>重跑同日日报不会产生第二行（唯一键 uk_tenant_digest_date 兜底）。
     */
    int upsert(RiskIntelDigest digest);

    /**
     * 查某天已生成的日报（重跑前判断是否已有数据，供日志与测试断言）
     * <p>等价 SQL：{@code SELECT ... FROM risk_intel_digest WHERE tenant_id = ? AND digest_date = ? AND is_deleted = 0}
     */
    RiskIntelDigest selectByDate(@Param("tenantId") Long tenantId,
                                 @Param("digestDate") java.time.LocalDate digestDate);
}
