package cn.greensmartplanet.gsc.risk.entity;

import cn.greensmartplanet.gsc.risk.enums.RiskSourceType;
import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 地缘情报数据源配置实体
 * <p>
 * 采集器每轮开始前按 {@code source_code} 取行，成功后回写游标/状态；
 * 采集失败只更新 last_status/last_error，不影响其它源（规格 §14：单源失败独立降级）。
 *
 * @author gsc
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("risk_intel_source")
public class RiskIntelSource {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    /** 租户ID，0=平台级公共源 */
    private Long tenantId;

    /** 源编码（gdelt/gdacs/federal_register/ofac/opensanctions/un） */
    private String sourceCode;

    /** 源名称 */
    private String sourceName;

    /** 源类型：取值见 {@link RiskSourceType}（落库为 VARCHAR） */
    private String sourceType;

    /** 源地址（与 YML 同源，便于排查） */
    private String baseUrl;

    /** 是否启用 */
    private Integer enabled;

    /** 最小请求间隔（毫秒），限频真实生效口径 */
    private Integer minIntervalMs;

    /** 增量游标：名单版本 / 上次发布时间 */
    private String lastCursor;

    /** 上次采集时间 */
    private LocalDateTime lastFetchedAt;

    /** 上次成功时间 */
    private LocalDateTime lastSuccessAt;

    /** 上次结果：SUCCESS/FAILED/SKIPPED */
    private String lastStatus;

    /** 上次失败原因（截断，不含密钥） */
    private String lastError;

    /** 累计成功轮次 */
    private Integer successCount;

    /** 累计失败轮次 */
    private Integer failureCount;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    @TableField(fill = FieldFill.INSERT)
    private Integer isDeleted;
}
