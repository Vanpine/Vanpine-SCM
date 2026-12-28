package cn.greensmartplanet.gsc.risk.controller;

import cn.greensmartplanet.gsc.common.result.PageResult;
import cn.greensmartplanet.gsc.common.result.R;
import cn.greensmartplanet.gsc.framework.audit.AuditLog;
import cn.greensmartplanet.gsc.risk.projection.RiskIntelEventRow;
import cn.greensmartplanet.gsc.risk.projection.SourceCountRow;
import cn.greensmartplanet.gsc.risk.service.RiskIntelAdminService;
import cn.greensmartplanet.gsc.risk.vo.RiskIntelDigestVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

/**
 * 地缘风险情报控制器（工作台数据源 + 超管运维入口）
 * <p>
 * 薄壳：只做参数接收、Service 委托与 R 包装，不含任何业务判断与 SQL（CLAUDE.md §8.2 第 4 条）。
 * <p>
 * 权限拆分：地缘风险展示已并入工作台，对所有登录用户开放（工作台全员可见）；
 * 「立即采集」「生成日报」是平台级运维动作，仍然只给超管。
 * 原类级 {@code risk-intel} 权限点随独立菜单一并下线 —— 保留会让采购/供应商角色
 * 在工作台里拿不到列表数据，而该权限点已无分配入口。
 *
 * @author gsc
 */
@RestController
@RequestMapping("/api/admin/risk-intel")
@RequiredArgsConstructor
@Tag(name = "地缘风险情报", description = "六源地缘事件查询、手动采集与每日日报")
public class RiskIntelController {

    private final RiskIntelAdminService riskIntelAdminService;

    /**
     * 地缘风险事件分页列表
     * <p>
     * 分页参数合法性由 Service 收敛，Controller 不重复校验。
     * 不加方法级权限注解 = 走 SecurityConfig 的 {@code anyRequest().authenticated()}，
     * 即登录即可访问（工作台全员可见）。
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
            @Parameter(description = "数据源编码：gdelt/gdacs/federal_register/ofac/opensanctions/un")
            @RequestParam(required = false) String sourceCode) {
        return R.ok(riskIntelAdminService.pageEvents(page, pageSize, eventType, minSeverity, keyword, country, sourceCode));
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
        return R.ok(riskIntelAdminService.listSources());
    }

    /**
     * 手动触发一轮采集（全部启用源，异步执行，立即返回）
     * <p>
     * 全量名单源单轮可能耗时数分钟，因此后台执行；进度看列表与数据源最近采集时间。
     * 运维动作，仅超管可用。
     */
    @Operation(summary = "手动触发地缘情报采集（异步）")
    @PreAuthorize("hasAnyAuthority('*:*:*', 'admin')")
    @AuditLog(module = "地缘风险情报", operation = "CREATE", desc = "手动触发地缘情报采集", targetType = "RiskIntelEvent")
    @PostMapping("/collect")
    public R<Void> collect() {
        riskIntelAdminService.triggerCollect();
        return R.ok();
    }

    /**
     * 生成地缘风险日报（同日重跑覆盖，不产生第二行）
     *
     * @param date 自然日，格式 yyyy-MM-dd；不传默认昨天
     */
    @Operation(summary = "生成地缘风险日报")
    @PreAuthorize("hasAnyAuthority('*:*:*', 'admin')")
    @AuditLog(module = "地缘风险情报", operation = "CREATE", desc = "生成地缘风险日报", targetType = "RiskIntelDigest")
    @PostMapping("/digest/generate")
    public R<RiskIntelDigestVO> generateDigest(
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate date) {
        return R.ok(riskIntelAdminService.generateDigest(date));
    }
}
