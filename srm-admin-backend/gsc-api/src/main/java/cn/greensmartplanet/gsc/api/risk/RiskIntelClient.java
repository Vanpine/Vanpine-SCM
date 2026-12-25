package cn.greensmartplanet.gsc.api.risk;

import cn.greensmartplanet.gsc.api.constant.ServiceNameConstants;
import cn.greensmartplanet.gsc.api.risk.dto.RiskIntelOverviewDTO;
import cn.greensmartplanet.gsc.api.risk.factory.RiskIntelClientFallbackFactory;
import cn.greensmartplanet.gsc.common.result.R;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * 风险情报域 Feign 客户端契约 —— 工作台地缘风险聚合
 * <p>
 * 契约约定（调用方与提供方共同遵守）：
 * <ul>
 *   <li>提供方 gsc-service-risk 的 InternalRiskIntelController 声明同路径接口，
 *       URL/参数编译期由本接口约定，两端同步修改</li>
 *   <li>平台域工作台 BFF 经此契约聚合地缘风险数据，替代跨服务直查 risk_intel_event 表</li>
 *   <li>返回契约 DTO，集合字段已兜底为空列表</li>
 *   <li>降级（FallbackFactory）：风险数据是工作台展示性数据，risk 不可用时返回全 0 +
 *       空列表 + warn 日志，工作台其余部分照常渲染</li>
 * </ul>
 * <p>
 * 提供方为 {@code /internal/**} 接口，由 InternalAuthFilter 校验 X-Internal-Secret，
 * 网关另有 InternalBlockWebFilter 拒绝外部直连。
 *
 * @author gsc
 */
@FeignClient(
        name = ServiceNameConstants.GSC_RISK_SERVICE,
        path = "/internal/risk-intel",
        contextId = "riskIntelClient",
        fallbackFactory = RiskIntelClientFallbackFactory.class)
public interface RiskIntelClient {

    /**
     * 工作台地缘风险概览（全员可见）
     *
     * @param hours 地图/类型分布/最新事件的时间窗口（小时）：24 / 168 / 720
     * @param top   最新事件条数
     */
    @GetMapping("/overview")
    R<RiskIntelOverviewDTO> getOverview(@RequestParam("hours") int hours,
                                        @RequestParam("top") int top);
}
