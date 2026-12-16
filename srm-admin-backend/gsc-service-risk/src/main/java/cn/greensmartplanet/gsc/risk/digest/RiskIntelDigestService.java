package cn.greensmartplanet.gsc.risk.digest;

import cn.greensmartplanet.gsc.risk.entity.RiskIntelDigest;

import java.time.LocalDate;

/**
 * 每日汇总（日报）生成
 * <p>
 * Phase 0 只做「生成 + 落库」，对外接口（GET /api/risk-intel/digest/latest）在后续阶段随
 * gsc-api-risk 一起提供；risk_intel_digest 的字段已按规格 §11.4 的展示口径设计。
 *
 * @author gsc
 */
public interface RiskIntelDigestService {

    /**
     * 生成（或重算）某一天的汇总。同日重跑走 upsert，不产生第二行。
     *
     * @param date 自然日（Asia/Shanghai）
     * @return 落库后的汇总实体
     */
    RiskIntelDigest generateDaily(LocalDate date);
}
