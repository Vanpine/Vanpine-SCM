package cn.greensmartplanet.gsc.risk.service;

import cn.greensmartplanet.gsc.common.result.PageResult;
import cn.greensmartplanet.gsc.risk.projection.RiskIntelEventRow;
import cn.greensmartplanet.gsc.risk.projection.SourceCountRow;

import java.util.List;

/**
 * 地缘风险情报查询（事件分页 / 数据源选项）
 *
 * @author gsc
 */
public interface RiskIntelQueryService {

    /**
     * 事件分页查询
     * <p>
     * 分页参数在入口收敛到合法区间，禁止把非法页码换算成负 offset（CLAUDE.md §8.1 第 5 条）。
     *
     * @param pageNum     页码，从 1 开始；小于 1 按 1 处理
     * @param pageSize    每页条数，收敛到 [1, 100]；未传按默认 10
     * @param eventType   事件类型过滤，null/空 不过滤
     * @param minSeverity 最低严重度过滤，null 不过滤
     * @param keyword     标题/摘要模糊匹配，null/空 不过滤
     * @param country     国家 ISO2 码过滤（工作台地图点击下钻），null/空 不过滤
     * @param sourceCode  数据源编码过滤（risk_intel_source.source_code），null/空 不过滤
     */
    PageResult<RiskIntelEventRow> pageEvents(int pageNum, int pageSize, String eventType,
                                            Integer minSeverity, String keyword, String country,
                                            String sourceCode);

    /**
     * 数据源选项（列表页「数据源」下拉）
     * <p>
     * 返回全部已配置的情报源及其库内事件数，无数据的源也在列表中，
     * 由前端标注「无数据」—— 这样用户能区分「这个源没筛到」和「这个源本身没产出」。
     */
    List<SourceCountRow> listSources();
}
