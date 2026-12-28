package cn.greensmartplanet.gsc.risk.service;

import cn.greensmartplanet.gsc.risk.entity.RiskIntelDigest;
import cn.greensmartplanet.gsc.risk.vo.RiskIntelDigestVO;

import java.time.LocalDate;

/**
 * 每日汇总（日报）生成
 * <p>
 * 调度器用 {@link #generateDaily(LocalDate)} 生成落库；管理端入口用
 * {@link #generateDigest(LocalDate)} 生成并返回展示 VO。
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

    /**
     * 生成指定自然日的日报并转为展示 VO。
     *
     * @param date 自然日；未传时默认昨天（与每日 08:30 定时任务口径一致）
     * @return 日报 VO
     */
    RiskIntelDigestVO generateDigest(LocalDate date);
}
