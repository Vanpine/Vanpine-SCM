package cn.greensmartplanet.gsc.risk.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 地缘风险每日汇总实体（日报数据源，对应规格 §11.4）
 * <p>
 * 一天一行（tenant_id + digest_date 唯一），重复生成走 upsert，天然幂等。
 * 统计口径只计入 RAW/NORMALIZED 事件，MERGED 与 DISCARDED 不计入，
 * 避免同一事件被多个源重复计数。
 *
 * @author gsc
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("risk_intel_digest")
public class RiskIntelDigest {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    /** 租户ID，0=平台级全局日报 */
    private Long tenantId;

    /** 汇总日期（自然日） */
    private LocalDate digestDate;

    /** 事件总数（不含 MERGED/DISCARDED） */
    private Integer totalEvents;

    /** HIGH 事件数（severity >= 75） */
    private Integer highCount;

    /** MEDIUM 事件数（50-74） */
    private Integer mediumCount;

    /** LOW 事件数（< 50） */
    private Integer lowCount;

    /** 有产出的数据源数量 */
    private Integer sourceCount;

    /** 按事件类型计数（JSON 对象文本） */
    private String typeCounts;

    /** 按国家/地区计数（JSON 对象文本） */
    private String countryCounts;

    /** 重点事件（JSON 数组文本，含原文链接） */
    private String topEvents;

    /** 中文摘要 */
    private String summary;

    /** 生成时间 */
    private LocalDateTime generatedAt;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    @TableField(fill = FieldFill.INSERT)
    private Integer isDeleted;
}
