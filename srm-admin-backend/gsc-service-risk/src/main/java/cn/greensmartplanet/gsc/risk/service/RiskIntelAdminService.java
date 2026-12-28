package cn.greensmartplanet.gsc.risk.service;

import cn.greensmartplanet.gsc.common.result.PageResult;
import cn.greensmartplanet.gsc.risk.digest.RiskIntelDigestService;
import cn.greensmartplanet.gsc.risk.entity.RiskIntelDigest;
import cn.greensmartplanet.gsc.risk.mapper.RiskIntelEventMapper;
import cn.greensmartplanet.gsc.risk.projection.RiskIntelEventRow;
import cn.greensmartplanet.gsc.risk.projection.SourceCountRow;
import cn.greensmartplanet.gsc.risk.support.CountryNormalizer;
import cn.greensmartplanet.gsc.risk.support.RiskIntelAsyncRunner;
import cn.greensmartplanet.gsc.risk.support.Texts;
import cn.greensmartplanet.gsc.risk.vo.RiskIntelDigestVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.List;

/**
 * 地缘风险情报管理端用例（列表查询 / 手动采集 / 日报生成）
 * <p>
 * 承载全部参数校验与业务判断，Controller 只做参数接收与 R 包装（CLAUDE.md §8.2 第 4 条）。
 *
 * @author gsc
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RiskIntelAdminService {

    /** 默认每页条数 */
    private static final int DEFAULT_PAGE_SIZE = 10;
    /** 每页上限：防止前端传入超大 pageSize 拖垮查询 */
    private static final int MAX_PAGE_SIZE = 100;
    /**
     * 手动采集的分布式锁 TTL（秒）
     * <p>取 10 分钟：手动触发是「立即拉一次」的兜底动作，比定时任务（15/30/60 分钟）更短，
     * 抢不到锁就等其他实例跑完，避免同一源被多实例同时打。全量名单源单轮可能超过 10 分钟，
     * 届时锁提前过期会让第二个实例重复拉取——下一次触发前会自行结束，不会数据错乱（写入幂等）。
     */
    private static final long MANUAL_COLLECT_LOCK_TTL_SECONDS = 600L;

    private final RiskIntelEventMapper eventMapper;
    private final RiskIntelDigestService digestService;
    private final RiskIntelCollectService collectService;
    private final RiskIntelAsyncRunner asyncRunner;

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

    /**
     * 数据源选项（列表页「数据源」下拉）
     * <p>
     * 返回全部已配置的情报源及其库内事件数，无数据的源（如当前采集失败的 GDELT）也在列表中，
     * 由前端标注「无数据」—— 这样用户能区分「这个源没筛到」和「这个源本身没产出」。
     */
    public List<SourceCountRow> listSources() {
        return eventMapper.selectSourceCounts();
    }

    /**
     * 手动触发一轮采集（全部启用源）
     * <p>
     * 异步执行并立即返回：多个源顺序采一轮可能耗时数十秒，
     * 同步执行会打穿网关 response-timeout（CLAUDE.md §7.0）。
     * <p>
     * <b>为什么用 @Async 而不是 MQ</b>：手动采集是「立即拉一次」的旁路兜底动作——
     * 丢了也不影响数据完整性（定时任务 15/30/60 分钟一轮会自然补齐）、不跨服务解耦、
     * 不需要重试与死信；且每个源在 collectService 内部仍有 Redis 锁互斥，
     * 多实例并发触发时只有抢到锁的实例真正打第三方源。
     */
    public void triggerCollect() {
        asyncRunner.run(() -> {
            try {
                collectService.collectAll(MANUAL_COLLECT_LOCK_TTL_SECONDS);
            } catch (Exception e) {
                // @Async 内异常不会回到调用方，必须自己兜住并留痕（CLAUDE.md §7.0）
                log.error("[风险采集][手动触发] 执行失败，等待下一轮定时任务补齐", e);
            }
        });
    }

    /**
     * 生成指定自然日的地缘风险日报
     * <p>
     * 同日重跑走 upsert（唯一键 tenant_id + digest_date），不会产生第二行。
     *
     * @param date 自然日；未传时默认昨天（与每日 08:30 定时任务口径一致）
     */
    public RiskIntelDigestVO generateDigest(LocalDate date) {
        LocalDate target = date == null ? LocalDate.now().minusDays(1) : date;
        RiskIntelDigest digest = digestService.generateDaily(target);
        return RiskIntelDigestVO.from(digest);
    }
}
