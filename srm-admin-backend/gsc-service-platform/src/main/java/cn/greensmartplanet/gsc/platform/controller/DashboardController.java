package cn.greensmartplanet.gsc.platform.controller;

import cn.greensmartplanet.gsc.common.result.R;
import cn.greensmartplanet.gsc.framework.security.JwtUserDetails;
import cn.greensmartplanet.gsc.platform.service.DashboardService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 工作台 Controller — 平台域 BFF（阶段 8.1 从旧单体迁入，URL 不变）
 * <p>
 * 本域计数本地查，询盘/合同与交付/超期计数经 Feign 聚合 trade/delivery，
 * 前端 /api/admin/dashboard 零改动。
 * <p>
 * ⚠️ 角色只认登录态：此前角色由前端 query 参数传入且后端不校验，
 * 任意登录用户改一个参数就能看到超管视角（全平台租户数、合同总数）。
 * 现在角色一律从 JWT 的角色声明推导，前端传什么都不作数。
 *
 * @author gsc
 */
@RestController
@RequestMapping("/api/admin/dashboard")
@RequiredArgsConstructor
@Tag(name = "工作台")
public class DashboardController {

    private final DashboardService dashboardService;

    /** 获取工作台数据（按登录用户角色返回 stats/todos/recentActivities + 全员可见的 riskIntel） */
    @Operation(summary = "工作台统计")
    @GetMapping
    public R<Map<String, Object>> getDashboard(
            @Parameter(description = "地缘风险地图窗口（小时）：24/168/720，默认 24")
            @RequestParam(required = false) Integer riskHours,
            @AuthenticationPrincipal JwtUserDetails user) {
        // 角色取 JWT 里已验签的角色声明，不接受任何前端传值（防止改参数越权）
        return R.ok(dashboardService.getDashboard(user.getTenantId(), user.getRoles(), riskHours));
    }
}
