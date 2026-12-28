package cn.greensmartplanet.gsc.risk.controller;

import cn.greensmartplanet.gsc.common.result.PageResult;
import cn.greensmartplanet.gsc.common.result.R;
import cn.greensmartplanet.gsc.risk.projection.RiskIntelEventRow;
import cn.greensmartplanet.gsc.risk.projection.SourceCountRow;
import cn.greensmartplanet.gsc.risk.service.RiskIntelQueryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 地缘风险情报查询控制器（事件列表 + 数据源选项）
 * <p>
 * 薄壳：只做参数接收、Service 委托与 R 包装，不含任何业务判断与 SQL（CLAUDE.md §8.2 第 4 条）。
 * <p>
 * 权限：地缘风险展示已并入工作台，对所有登录用户开放；不加方法级权限注解即走
 * SecurityConfig 的 {@code anyRequest().authenticated()}。
 * 运维动作（「立即采集」「生成日报」）在 {@link RiskIntelOpsController}，仅超管可用。
 *
 * @author gsc
 */
@RestController
@RequestMapping("/api/admin/risk-intel")
@RequiredArgsConstructor
@Tag(name = "地缘风险情报", description = "多源地缘事件查询与数据源选项")
public class RiskIntelController {

    private final RiskIntelQueryService riskIntelQueryService;

    /**
     * 地缘风险事件分页列表
     * <p>
     * 分页参数合法性由 Service 收敛，Controller 不重复校验。
     */
    @Operation(summary = "地缘风险事件分页")
    @GetMapping("/events")
    public R<PageResult<RiskIntelEventRow>> pageEvents(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) String eventType,
            @RequestParam(required = false) Integer minSeverity,
            @RequestParam(required = false) String keyword,
            @Parameter(description = "国家 ISO2 码（工作台地图点击下钻）")
            @RequestParam(required = false) String country,
            @Parameter(description = "数据源编码（risk_intel_source.source_code，如 gdelt/gdacs/federal_register）")
            @RequestParam(required = false) String sourceCode) {
        return R.ok(riskIntelQueryService.pageEvents(page, pageSize, eventType, minSeverity, keyword, country, sourceCode));
    }

    /**
     * 数据源选项（列表页「数据源」下拉）
     * <p>
     * 返回全部已配置源及库内事件数；无数据的源也在列表里（eventCount = 0），
     * 前端标注「无数据」，便于区分「没筛到」与「源本身没产出」。
     */
    @Operation(summary = "地缘风险数据源选项")
    @GetMapping("/sources")
    public R<List<SourceCountRow>> listSources() {
        return R.ok(riskIntelQueryService.listSources());
    }
}
