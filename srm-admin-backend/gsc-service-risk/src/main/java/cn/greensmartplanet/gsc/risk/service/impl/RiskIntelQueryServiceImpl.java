package cn.greensmartplanet.gsc.risk.service.impl;

import cn.greensmartplanet.gsc.common.result.PageResult;
import cn.greensmartplanet.gsc.risk.mapper.RiskIntelEventMapper;
import cn.greensmartplanet.gsc.risk.projection.RiskIntelEventRow;
import cn.greensmartplanet.gsc.risk.projection.SourceCountRow;
import cn.greensmartplanet.gsc.risk.service.RiskIntelQueryService;
import cn.greensmartplanet.gsc.risk.support.CountryNormalizer;
import cn.greensmartplanet.gsc.risk.support.Texts;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 地缘风险情报查询（事件分页 / 数据源选项）
 *
 * @author gsc
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RiskIntelQueryServiceImpl implements RiskIntelQueryService {

    /** 默认每页条数 */
    private static final int DEFAULT_PAGE_SIZE = 10;
    /** 每页上限：防止前端传入超大 pageSize 拖垮查询 */
    private static final int MAX_PAGE_SIZE = 100;

    private final RiskIntelEventMapper eventMapper;

    @Override
    public PageResult<RiskIntelEventRow> pageEvents(int pageNum, int pageSize, String eventType,
                                                    Integer minSeverity, String keyword, String country,
                                                    String sourceCode) {
        // 1. 分页参数合法化：页码下限 1，页大小上下限收敛
        int safePage = Math.max(pageNum, 1);
        int safeSize = pageSize <= 0 ? DEFAULT_PAGE_SIZE : Math.min(pageSize, MAX_PAGE_SIZE);
        int offset = (safePage - 1) * safeSize;

        // 2. 国家过滤：前端传 ISO2，这里展开成该国家在 countries 列里的全部原始写法
        //    （"China"/"CN"/"中国" 混存，只匹配一种会漏数据）
        List<String> countryAliases = CountryNormalizer.rawAliasesOf(country);
        if (Texts.trimToNull(country) != null && countryAliases.isEmpty()) {
            // 未知国家码必须返回空：退化成「不过滤」会把全部事件当成该国结果返回，比空结果更有害
            return PageResult.of(List.of(), 0, safePage, safeSize);
        }

        // 3. 数据源编码去空白：前端清空下拉时可能传来空串，空串不能当有效过滤条件下推
        String safeSourceCode = Texts.trimToNull(sourceCode);

        // 4. 计数与取页用同一套过滤条件（XML 里抽了 Admin_Filter 共用），保证分页器页码准确
        long total = eventMapper.countForAdmin(eventType, minSeverity, keyword, countryAliases, safeSourceCode);
        List<RiskIntelEventRow> records = total == 0
                ? List.of()
                : eventMapper.selectPageForAdmin(eventType, minSeverity, keyword, countryAliases,
                        safeSourceCode, offset, safeSize);

        return PageResult.of(records, total, safePage, safeSize);
    }

    @Override
    public List<SourceCountRow> listSources() {
        return eventMapper.selectSourceCounts();
    }
}
