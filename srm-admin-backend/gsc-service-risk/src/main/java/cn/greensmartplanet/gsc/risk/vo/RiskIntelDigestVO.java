package cn.greensmartplanet.gsc.risk.vo;

import cn.greensmartplanet.gsc.risk.entity.RiskIntelDigest;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 地缘风险日报 VO
 * <p>
 * 只暴露展示所需字段：id 序列化为字符串防 JS 精度丢失，内部统计字段
 * （type_counts / country_counts / top_events 的原始 JSON 文本）不外抛，
 * 前端需要明细时走事件列表接口。
 *
 * @author gsc
 */
@Data
public class RiskIntelDigestVO {

    /** 日报主键（雪花 ID，序列化为字符串） */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;

    /** 汇总日期 */
    private LocalDate digestDate;

    /** 事件总数（不含 MERGED / DISCARDED） */
    private Integer totalEvents;

    /** HIGH 事件数（severity >= 75） */
    private Integer highCount;

    /** MEDIUM 事件数（severity 50-74） */
    private Integer mediumCount;

    /** LOW 事件数（severity < 50） */
    private Integer lowCount;

    /** 有产出的数据源数量 */
    private Integer sourceCount;

    /** 中文摘要（页面可直接展示） */
    private String summary;

    /** 生成时间 */
    private LocalDateTime generatedAt;

    /**
     * 实体转 VO；入参为 null 时返回 null（Feign 契约「查询不存在返回 data=null」口径）
     */
    public static RiskIntelDigestVO from(RiskIntelDigest digest) {
        if (digest == null) {
            return null;
        }
        RiskIntelDigestVO vo = new RiskIntelDigestVO();
        vo.setId(digest.getId());
        vo.setDigestDate(digest.getDigestDate());
        vo.setTotalEvents(digest.getTotalEvents());
        vo.setHighCount(digest.getHighCount());
        vo.setMediumCount(digest.getMediumCount());
        vo.setLowCount(digest.getLowCount());
        vo.setSourceCount(digest.getSourceCount());
        vo.setSummary(digest.getSummary());
        vo.setGeneratedAt(digest.getGeneratedAt());
        return vo;
    }
}
