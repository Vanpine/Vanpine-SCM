package cn.greensmartplanet.gsc.risk.entity;

import cn.greensmartplanet.gsc.risk.enums.RiskEventStatus;
import cn.greensmartplanet.gsc.risk.enums.RiskEventType;
import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 归一化地缘风险事件实体（规格 §7.1）
 * <p>
 * 去重两层：
 * <ol>
 *   <li>数据库唯一键 {@code uk_source_external(source_id, external_id)} —— 采集重放幂等</li>
 *   <li>{@code dedup_hash}（SimHash 64 位指纹）—— 24 小时内相似事件合并，
 *       重复项以 {@link RiskEventStatus#MERGED} 落库并指向主事件，保留多源印证证据</li>
 * </ol>
 * JSON 字段（countries/actors/hs_codes/routes/ports）以 JSON 文本存 VARCHAR(TEXT)，
 * 由服务层用 ObjectMapper 读写，与仓库既有写法一致（不引入额外 TypeHandler）。
 *
 * @author gsc
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("risk_intel_event")
public class RiskIntelEvent {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    /** 租户ID，0=平台级公共事件 */
    private Long tenantId;

    /** 来源ID -> risk_intel_source.id */
    private Long sourceId;

    /** 源内唯一标识（入库幂等键之一，必填） */
    private String externalId;

    /** SimHash 64 位指纹（16 位十六进制） */
    private String dedupHash;

    /** 标题 */
    private String title;

    /** 摘要 */
    private String summary;

    /** 原文链接（强制非空） */
    private String url;

    /** 原文引用 */
    private String evidenceQuote;

    /** 源发布时间（源未提供时回填采集时间） */
    private LocalDateTime publishedAt;

    /** 采集时间 */
    private LocalDateTime fetchedAt;

    /** 事件类型：取值见 {@link RiskEventType}（落库为 VARCHAR，与仓库既有 risk_type 写法一致） */
    private String eventType;

    /** 严重度 0-100（Phase 0 为源信号基线） */
    private Integer severity;

    /** 置信度 0-1 */
    private BigDecimal confidence;

    /** 涉及国家/地区（JSON 数组文本） */
    private String countries;

    /** 涉及行为体（JSON 数组文本） */
    private String actors;

    /** 受影响 HS 码（JSON 数组文本） */
    private String hsCodes;

    /** 受影响航线（JSON 数组文本） */
    private String routes;

    /** 受影响港口（JSON 数组文本） */
    private String ports;

    /** 处理状态：取值见 {@link RiskEventStatus} */
    private String status;

    /** 相似合并指向的主事件ID */
    private Long mergedIntoId;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    @TableField(fill = FieldFill.INSERT)
    private Integer isDeleted;
}
