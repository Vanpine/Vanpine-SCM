package cn.greensmartplanet.gsc.risk.support;

import cn.greensmartplanet.gsc.risk.enums.RiskEventType;

/**
 * 事件类型 → 严重度基线（Phase 0 口径）
 * <p>
 * ⚠️ 这不是规格 §10.2 的暴露评分（baseSeverity × proximityWeight × escalationFactor），
 * 那套评分依赖租户的供应商/订单/航线暴露映射，属于 Phase 1/2。这里只给「源信号本身多严重」
 * 一个确定性的基线，保证 Phase 0 日报能做分级统计；Phase 1 抽取服务会用模型结果覆盖。
 *
 * @author gsc
 */
public final class SeverityBaselines {

    private SeverityBaselines() {
    }

    /** 按事件类型取值 0-100 */
    public static int of(RiskEventType type) {
        if (type == null) {
            return 30;
        }
        return switch (type) {
            case EXPORT_CONTROL -> 75;
            case SANCTION -> 70;
            case ROUTE_DISRUPTION -> 70;
            case TARIFF -> 65;
            case CONFLICT -> 60;
            case PORT_CONGESTION -> 55;
            case POLICY -> 50;
            case WEATHER -> 45;
            case OTHER -> 30;
        };
    }
}
