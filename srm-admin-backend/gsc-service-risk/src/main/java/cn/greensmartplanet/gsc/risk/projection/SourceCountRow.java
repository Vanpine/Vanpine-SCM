package cn.greensmartplanet.gsc.risk.projection;

import lombok.Data;

/**
 * 数据源选项投影 —— 每个情报源及其可用事件数
 * <p>
 * 供列表页「数据源」下拉使用。之所以连条数一起返回：各源的量级差两个数量级
 * （实测不同源之间可差两三个数量级），把条数摆在选项上，
 * 用户才知道该筛哪个；采集失败、当前无数据的源（如 GDELT）也能显示成「无数据」
 * 而不是凭空消失，便于判断是「没筛到」还是「源本身没产出」。
 *
 * @author gsc
 */
@Data
public class SourceCountRow {

    /** 源编码（risk_intel_source.source_code，如 gdelt/gdacs/federal_register） */
    private String sourceCode;

    /** 源名称 */
    private String sourceName;

    /** 库内可用事件数（只计 RAW/NORMALIZED 且未删除） */
    private Integer eventCount;
}
