package cn.greensmartplanet.gsc.api.risk.factory;

import cn.greensmartplanet.gsc.api.risk.RiskIntelClient;
import cn.greensmartplanet.gsc.api.risk.dto.RiskIntelOverviewDTO;
import cn.greensmartplanet.gsc.common.result.R;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.openfeign.FallbackFactory;
import org.springframework.stereotype.Component;

/**
 * 风险情报域 Feign 降级工厂 —— 降级返回全 0 + 空列表
 * <p>
 * 地缘风险是工作台展示性数据，risk 域不可用时工作台照常渲染（面板显示暂无数据），
 * 配合 warn 日志人工兜底。与 {@code DeliveryStatsClientFallbackFactory} 同口径。
 *
 * @author gsc
 */
@Slf4j
@Component
public class RiskIntelClientFallbackFactory implements FallbackFactory<RiskIntelClient> {

    @Override
    public RiskIntelClient create(Throwable cause) {
        return (hours, top) -> {
            log.warn("风险情报服务不可用，工作台地缘风险降级为空数据: hours={}, top={}, cause={}",
                    hours, top, cause != null ? cause.getMessage() : "unknown");
            return R.ok(RiskIntelOverviewDTO.empty());
        };
    }
}
