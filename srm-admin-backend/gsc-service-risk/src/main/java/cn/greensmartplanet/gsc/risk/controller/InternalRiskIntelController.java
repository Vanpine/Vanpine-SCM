package cn.greensmartplanet.gsc.risk.controller;

import cn.greensmartplanet.gsc.api.risk.dto.RiskIntelOverviewDTO;
import cn.greensmartplanet.gsc.common.result.R;
import cn.greensmartplanet.gsc.risk.service.RiskIntelOverviewService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 风险情报内部接口 —— 仅服务间经内网服务发现（Feign）调用
 * <p>
 * 网关的 InternalBlockWebFilter 拒绝外部直连 /internal/**，框架的 InternalAuthFilter
 * 另校验 X-Internal-Secret 请求头，两道防线。
 * <p>
 * ⚠️ 路径一致性：本控制器路径与 gsc-api 的 RiskIntelClient 契约保持一致（契约接口为
 * 调用方声明，提供方不实现该接口，两端路径由本注释约定同步修改）。
 *
 * @author gsc
 */
@RestController
@RequestMapping("/internal/risk-intel")
@RequiredArgsConstructor
public class InternalRiskIntelController {

    private final RiskIntelOverviewService riskIntelOverviewService;

    /**
     * 工作台地缘风险概览（平台域工作台 BFF 聚合调用）
     *
     * @param hours 地图/类型分布/最新事件的窗口（小时）：24 / 168 / 720，非法值按 24 处理
     * @param top   最新事件条数
     */
    @GetMapping("/overview")
    public R<RiskIntelOverviewDTO> overview(@RequestParam(defaultValue = "24") int hours,
                                            @RequestParam(defaultValue = "8") int top) {
        return R.ok(riskIntelOverviewService.overview(hours, top));
    }
}
