package cn.greensmartplanet.gsc.risk.controller;

import cn.greensmartplanet.gsc.common.result.R;
import cn.greensmartplanet.gsc.framework.audit.AuditLog;
import cn.greensmartplanet.gsc.risk.service.RiskIntelCollectService;
import cn.greensmartplanet.gsc.risk.service.RiskIntelDigestService;
import cn.greensmartplanet.gsc.risk.vo.RiskIntelDigestVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/**
 * 地缘风险情报运维控制器（手动采集 / 生成日报）
 * <p>
 * 薄壳：只做参数接收、Service 委托与 R 包装，不含任何业务判断与 SQL（CLAUDE.md §8.2 第 4 条）。
 * <p>
 * 权限：「立即采集」「生成日报」是平台级运维动作，仅超管可用。
 *
 * @author gsc
 */
@RestController
@RequestMapping("/api/admin/risk-intel")
@RequiredArgsConstructor
@Tag(name = "地缘风险情报运维", description = "手动触发采集与每日日报生成")
public class RiskIntelOpsController {

    private final RiskIntelCollectService riskIntelCollectService;
    private final RiskIntelDigestService riskIntelDigestService;

    /**
     * 手动触发一轮采集（全部启用源，异步执行，立即返回）
     * <p>
     * 全量采集单轮可能耗时数十秒，因此后台执行；进度看列表与数据源最近采集时间。
     */
    @Operation(summary = "手动触发地缘情报采集（异步）")
    @PreAuthorize("hasAnyAuthority('*:*:*', 'admin')")
    @AuditLog(module = "地缘风险情报", operation = "CREATE", desc = "手动触发地缘情报采集", targetType = "RiskIntelEvent")
    @PostMapping("/collect")
    public R<Void> collect() {
        riskIntelCollectService.triggerCollect();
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
        return R.ok(riskIntelDigestService.generateDigest(date));
    }
}
